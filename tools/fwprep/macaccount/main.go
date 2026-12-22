// SPDX-License-Identifier: GPL-3.0-or-later
// Edits only iDroid's provisioned macOS account while the guest is offline.
// Credentials are accepted on a bounded private stdin pipe, never as command arguments.
package main

import (
	"crypto/pbkdf2"
	"crypto/rand"
	"crypto/sha512"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"unicode"
	"unicode/utf8"

	"github.com/blacktop/go-plist"
)

const account = "private/var/db/dslocal/nodes/Default/users/darwin.plist"
const loginWindow = "Library/Preferences/com.apple.loginwindow.plist"
const maxRecord = 2 << 20
const iterations = 210000

var (
	errInvalid     = errors.New("invalid request")
	errPassword    = errors.New("incorrect current password")
	errUnsupported = errors.New("unsupported account record")
	errSRP         = errors.New("SRP verifier mismatch")
)

type request struct {
	DisplayName     string `json:"displayName"`
	CurrentPassword string `json:"currentPassword"`
	NewPassword     string `json:"newPassword"`
}

func main() {
	if len(os.Args) != 2 {
		os.Exit(2)
	}
	dec := json.NewDecoder(io.LimitReader(os.Stdin, 16384))
	dec.DisallowUnknownFields()
	var req request
	if err := dec.Decode(&req); err != nil {
		os.Exit(2)
	}
	var extra any
	if err := dec.Decode(&extra); err != io.EOF {
		os.Exit(2)
	}
	if err := update(os.Args[1], req); err != nil {
		switch {
		case errors.Is(err, errInvalid):
			os.Exit(2)
		case errors.Is(err, errPassword):
			os.Exit(3)
		case errors.Is(err, errSRP):
			os.Exit(8)
		case errors.Is(err, errUnsupported):
			os.Exit(4)
		default:
			os.Exit(5)
		}
	}
}

func field(m map[string]any, k string) string {
	switch a := m[k].(type) {
	case []string:
		if len(a) == 1 {
			return a[0]
		}
	case []any:
		if len(a) == 1 {
			s, _ := a[0].(string)
			return s
		}
	}
	return ""
}

func records(v any) ([]byte, bool) {
	switch a := v.(type) {
	case [][]byte:
		if len(a) == 1 && len(a[0]) > 0 {
			return a[0], true
		}
	case []any:
		if len(a) == 1 {
			b, ok := a[0].([]byte)
			return b, ok && len(b) > 0
		}
	}
	return nil, false
}

func number(v any) int {
	switch n := v.(type) {
	case uint64:
		if n <= 2000000 {
			return int(n)
		}
	case int64:
		if n >= 0 && n <= 2000000 {
			return int(n)
		}
	case int:
		if n >= 0 && n <= 2000000 {
			return n
		}
	}
	return 0
}

func shadow(record map[string]any) (map[string]any, []byte, int, []byte, error) {
	raw, ok := records(record["ShadowHashData"])
	if !ok {
		return nil, nil, 0, nil, errUnsupported
	}
	var outer map[string]any
	if _, err := plist.Unmarshal(raw, &outer); err != nil || len(outer) < 1 {
		return nil, nil, 0, nil, errUnsupported
	}
	hash, ok := outer["SALTED-SHA512-PBKDF2"].(map[string]any)
	if !ok {
		return nil, nil, 0, nil, errUnsupported
	}
	salt, ok1 := hash["salt"].([]byte)
	entropy, ok2 := hash["entropy"].([]byte)
	iter := number(hash["iterations"])
	if !ok1 || !ok2 || len(salt) < 16 || len(salt) > 64 || len(entropy) < 32 || len(entropy) > 128 || iter < 1000 {
		return nil, nil, 0, nil, errUnsupported
	}
	return outer, salt, iter, entropy, nil
}

func valid(req request) bool {
	if req.DisplayName == "" && req.NewPassword == "" {
		return false
	}
	if req.DisplayName != "" {
		if strings.TrimSpace(req.DisplayName) != req.DisplayName || utf8.RuneCountInString(req.DisplayName) > 80 || !utf8.ValidString(req.DisplayName) {
			return false
		}
		for _, c := range req.DisplayName {
			if unicode.IsControl(c) {
				return false
			}
		}
	}
	if req.CurrentPassword == "" || len(req.CurrentPassword) > 1024 {
		return false
	}
	if req.NewPassword != "" {
		if !utf8.ValidString(req.NewPassword) || utf8.RuneCountInString(req.NewPassword) < 8 ||
			len(req.NewPassword) > 1024 || strings.ContainsRune(req.NewPassword, 0) || req.NewPassword == req.CurrentPassword {
			return false
		}
	}
	return true
}

// Refuse symlinks, non-regular records and large files. The app supplies only its own Mac root.
// All callers hold the Android guest lifecycle lock and have verified no guest is running.
func checked(root, relative string) (string, os.FileInfo, error) {
	p := filepath.Clean(root)
	if !filepath.IsAbs(p) {
		return "", nil, errUnsupported
	}
	info, err := os.Lstat(p)
	if err != nil || !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
		return "", nil, errUnsupported
	}
	parts := strings.Split(relative, "/")
	for i, part := range parts {
		p = filepath.Join(p, part)
		info, err = os.Lstat(p)
		if err != nil {
			return "", nil, err
		}
		if info.Mode()&os.ModeSymlink != 0 || (i < len(parts)-1 && !info.IsDir()) {
			return "", nil, errUnsupported
		}
	}
	if !info.Mode().IsRegular() || info.Size() < 1 || info.Size() > maxRecord {
		return "", nil, errUnsupported
	}
	return p, info, nil
}

func readDict(path string) (map[string]any, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var d map[string]any
	if _, err = plist.Unmarshal(b, &d); err != nil || d == nil {
		return nil, errUnsupported
	}
	return d, nil
}

func update(root string, req request) error {
	if !valid(req) {
		return errInvalid
	}
	path, info, err := checked(root, account)
	if err != nil {
		return err
	}
	user, err := readDict(path)
	if err != nil {
		return err
	}
	if field(user, "name") != "darwin" || field(user, "uid") != "501" || field(user, "gid") != "20" ||
		field(user, "home") != "/Users/darwin" || !strings.EqualFold(field(user, "generateduid"), "DAC00501-0000-4000-8000-000000000501") {
		return errUnsupported
	}
	// No credential reset, even for name-only changes. Only the local shadow-hash account is supported.
	outer, salt, iter, expected, err := shadow(user)
	if err != nil {
		return err
	}
	got, err := pbkdf2.Key(sha512.New, req.CurrentPassword, salt, iter, len(expected))
	if err != nil {
		return errUnsupported
	}
	if subtle.ConstantTimeCompare(got, expected) != 1 {
		return errPassword
	}
	if req.DisplayName != "" {
		user["realname"] = []string{req.DisplayName}
	}
	var bannerPath string
	var bannerInfo os.FileInfo
	var bannerEncoded []byte
	if req.NewPassword != "" {
		// Refuse accounts with other authentication methods, tokens or changed hash formats.
		if field(user, "authentication_authority") != ";ShadowHash;HASHLIST:<SALTED-SHA512-PBKDF2,SRP-RFC5054-4096-SHA512-PBKDF2>" {
			return errUnsupported
		}
		if err = updateSRP(outer, req.CurrentPassword, req.NewPassword); err != nil {
			return err
		}
		var exists bool
		bannerPath, bannerInfo, err = checked(root, loginWindow)
		if err == nil {
			exists = true
		} else if !os.IsNotExist(err) {
			return err
		}
		if exists {
			banner, err := readDict(bannerPath)
			if err != nil {
				return err
			}
			if v, ok := banner["autoLoginUser"]; ok && v != "" {
				return errUnsupported
			}
			if banner["LoginwindowText"] == "Password: darwin" {
				delete(banner, "LoginwindowText")
				bannerEncoded, err = plist.Marshal(banner, plist.BinaryFormat)
				if err != nil {
					return err
				}
			}
		}
		fresh := make([]byte, 32)
		if _, err = rand.Read(fresh); err != nil {
			return err
		}
		entropy, err := pbkdf2.Key(sha512.New, req.NewPassword, fresh, iterations, len(expected))
		if err != nil {
			return err
		}
		outer["SALTED-SHA512-PBKDF2"] = map[string]any{
			"salt": fresh, "entropy": entropy, "iterations": iterations,
		}
		raw, err := plist.Marshal(outer, plist.BinaryFormat)
		if err != nil {
			return err
		}
		user["ShadowHashData"] = [][]byte{raw}
		delete(user, "hint") // no old or new password hint in the account
	}
	encoded, err := plist.Marshal(user, plist.BinaryFormat)
	if err != nil {
		return err
	}
	// Remove only the stock banner first. If the second atomic write fails, the original
	// password still works; losing only the default plaintext hint is harmless.
	if bannerEncoded != nil {
		if err = atomic(bannerPath, bannerEncoded, bannerInfo.Mode().Perm()); err != nil {
			return err
		}
	}
	return atomic(path, encoded, info.Mode().Perm()&0600)
}

func atomic(path string, b []byte, mode os.FileMode) error {
	f, err := os.CreateTemp(filepath.Dir(path), ".idroid-account-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	if err = f.Chmod(mode); err == nil {
		err = copyAttrs(path, f.Name())
	}
	if err == nil {
		_, err = f.Write(b)
	}
	if err == nil {
		err = f.Sync()
	}
	closeErr := f.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	return os.Rename(f.Name(), path)
}
