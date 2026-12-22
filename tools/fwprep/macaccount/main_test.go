// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"crypto/pbkdf2"
	"crypto/sha512"
	"crypto/subtle"
	"errors"
	"github.com/blacktop/go-plist"
	"os"
	"path/filepath"
	"testing"
)

func fixture(t *testing.T) (string, string, string) {
	t.Helper()
	root := t.TempDir()
	put := func(rel string, d map[string]any, mode os.FileMode) string {
		t.Helper()
		p := filepath.Join(root, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(p), 0700); err != nil {
			t.Fatal(err)
		}
		b, err := plist.Marshal(d, plist.BinaryFormat)
		if err != nil {
			t.Fatal(err)
		}
		if err = os.WriteFile(p, b, mode); err != nil {
			t.Fatal(err)
		}
		return p
	}
	salt := make([]byte, 32)
	entropy, err := pbkdf2.Key(sha512.New, "fixture-old-password", salt, 40000, 128)
	if err != nil {
		t.Fatal(err)
	}
	sh, err := plist.Marshal(map[string]any{"SALTED-SHA512-PBKDF2": map[string]any{"salt": salt, "entropy": entropy, "iterations": 40000}}, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	path := put(account, map[string]any{"name": []string{"darwin"}, "realname": []string{"Darwin"}, "uid": []string{"501"}, "gid": []string{"20"},
		"home": []string{"/Users/darwin"}, "generateduid": []string{"DAC00501-0000-4000-8000-000000000501"},
		"authentication_authority": []string{";ShadowHash;HASHLIST:<SALTED-SHA512-PBKDF2,SRP-RFC5054-4096-SHA512-PBKDF2>"},
		"ShadowHashData":           [][]byte{sh}, "hint": []string{"Password: darwin"}, "extra": []string{"do not remove"}}, 0600)
	banner := put(loginWindow, map[string]any{"LoginwindowText": "Password: darwin", "unrelated": true}, 0644)
	return root, path, banner
}
func contents(t *testing.T, p string) string {
	t.Helper()
	b, e := os.ReadFile(p)
	if e != nil {
		t.Fatal(e)
	}
	return string(b)
}
func TestIncorrectPasswordKeepsBytes(t *testing.T) {
	r, p, b := fixture(t)
	before, oldBanner := contents(t, p), contents(t, b)
	if !errors.Is(update(r, request{"Lucas", "incorrect", "another-strong-password"}), errPassword) {
		t.Fatal("did not reject")
	}
	if contents(t, p) != before || contents(t, b) != oldBanner {
		t.Fatal("mutated fixture")
	}
}
func TestNameOnlyAndPasswordChange(t *testing.T) {
	r, p, b := fixture(t)
	if err := update(r, request{"Lúcás 🌿", "fixture-old-password", ""}); err != nil {
		t.Fatal(err)
	}
	u, err := readDict(p)
	if err != nil {
		t.Fatal(err)
	}
	if field(u, "realname") != "Lúcás 🌿" || field(u, "home") != "/Users/darwin" || field(u, "extra") != "do not remove" {
		t.Fatal("metadata mismatch")
	}
	oldBanner := contents(t, b)
	if err = update(r, request{"", "fixture-old-password", "fixture-new-password"}); err != nil {
		t.Fatal(err)
	}
	u, err = readDict(p)
	if err != nil {
		t.Fatal(err)
	}
	_, salt, iter, expected, err := shadow(u)
	if err != nil {
		t.Fatal(err)
	}
	newHash, err := pbkdf2.Key(sha512.New, "fixture-new-password", salt, iter, len(expected))
	if err != nil {
		t.Fatal(err)
	}
	if subtle.ConstantTimeCompare(newHash, expected) != 1 || iter != iterations {
		t.Fatal("new password mismatch")
	}
	if _, ok := u["hint"]; ok {
		t.Fatal("hint retained")
	}
	if field(u, "realname") != "Lúcás 🌿" || field(u, "home") != "/Users/darwin" {
		t.Fatal("mutated account identity")
	}
	if contents(t, b) == oldBanner {
		t.Fatal("banner not updated")
	}
	l, err := readDict(b)
	if err != nil {
		t.Fatal(err)
	}
	if _, ok := l["LoginwindowText"]; ok || l["unrelated"] != true {
		t.Fatal("banner metadata mismatch")
	}
	if !errors.Is(update(r, request{"Different", "fixture-old-password", ""}), errPassword) {
		t.Fatal("old password still accepted")
	}
	if err = update(r, request{"Different", "fixture-new-password", ""}); err != nil {
		t.Fatal(err)
	}
}
func TestInvalidAndUnsupported(t *testing.T) {
	r, p, b := fixture(t)
	old, oldBanner := contents(t, p), contents(t, b)
	if !errors.Is(update(r, request{"Bad\nname", "fixture-old-password", ""}), errInvalid) {
		t.Fatal("bad name accepted")
	}
	if !errors.Is(update(r, request{"", "fixture-old-password", "short"}), errInvalid) {
		t.Fatal("short accepted")
	}
	if contents(t, p) != old || contents(t, b) != oldBanner {
		t.Fatal("mutated fixture")
	}
	// Never write a credential record if autologin is configured.
	x, err := plist.Marshal(map[string]any{"autoLoginUser": "darwin"}, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	if err = os.WriteFile(b, x, 0644); err != nil {
		t.Fatal(err)
	}
	if !errors.Is(update(r, request{"", "fixture-old-password", "fixture-new-password"}), errUnsupported) {
		t.Fatal("autologin accepted")
	}
	if contents(t, p) != old {
		t.Fatal("mutated fixture")
	}
}
