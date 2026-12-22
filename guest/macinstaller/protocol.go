// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"encoding/binary"
	"io"
	"os"
	"path/filepath"
	"strings"
	"unicode"
	"unicode/utf8"
)

func validName(s string) bool {
	if len(s) == 0 || len(s) > 220 || !utf8.ValidString(s) || strings.HasPrefix(s, ".") || strings.ContainsAny(s, "/\\:") {
		return false
	}
	for _, r := range s {
		if unicode.IsControl(r) {
			return false
		}
	}
	switch strings.ToLower(filepath.Ext(s)) {
	case ".dmg", ".pkg", ".xip":
		return true
	}
	return false
}
func readName(r io.Reader) (string, bool) {
	var h [3]byte
	if _, e := io.ReadFull(r, h[:]); e != nil || h[0] != 'I' {
		return "", false
	}
	n := binary.BigEndian.Uint16(h[1:])
	if n == 0 || n > 220 {
		return "", false
	}
	b := make([]byte, n)
	if _, e := io.ReadFull(r, b); e != nil {
		return "", false
	}
	name := string(b)
	return name, validName(name)
}
func installPath(root, name string) (string, bool) {
	if !validName(name) {
		return "", false
	}
	resolved, e := filepath.EvalSymlinks(root)
	if e != nil || resolved != root {
		return "", false
	}
	p := filepath.Join(root, name)
	st, e := os.Lstat(p)
	if e != nil || !st.Mode().IsRegular() {
		return "", false
	}
	return p, true
}
