// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"bytes"
	"encoding/binary"
	"os"
	"path/filepath"
	"testing"
)

func TestAllowed(t *testing.T) {
	for _, s := range []string{"Xcode.xip", "Setup.PKG", "élément.dmg", "Name (2).pkg"} {
		if !validName(s) {
			t.Fatal(s)
		}
	}
}
func TestReject(t *testing.T) {
	for _, s := range []string{"", "../evil.pkg", "a/b.dmg", "a\\b.pkg", "a:foo.xip", ".x.dmg", "thing.sh", "test\n.pkg", string([]byte{0xff})} {
		if validName(s) {
			t.Fatal("accepted", s)
		}
	}
}
func TestBounded(t *testing.T) {
	for _, s := range []string{"Demo.pkg", "../Demo.pkg"} {
		buf := []byte{'I', 0, 0}
		binary.BigEndian.PutUint16(buf[1:], uint16(len(s)))
		buf = append(buf, []byte(s)...)
		_, ok := readName(bytes.NewReader(buf))
		if ok != validName(s) {
			t.Fatal(s)
		}
	}
	if _, ok := readName(bytes.NewReader([]byte{'I', 0, 9, 'a'})); ok {
		t.Fatal("truncated")
	}
}
func TestFile(t *testing.T) {
	dir := t.TempDir()
	real, e := filepath.EvalSymlinks(dir)
	if e != nil {
		t.Fatal(e)
	}
	if e = os.WriteFile(filepath.Join(real, "demo.pkg"), []byte("x"), 0600); e != nil {
		t.Fatal(e)
	}
	if _, ok := installPath(real, "demo.pkg"); !ok {
		t.Fatal("not found")
	}
	if _, ok := installPath(real, "missing.pkg"); ok {
		t.Fatal("missing")
	}
	if e = os.Mkdir(filepath.Join(real, "folder.pkg"), 0700); e != nil {
		t.Fatal(e)
	}
	if _, ok := installPath(real, "folder.pkg"); ok {
		t.Fatal("dir")
	}
	if e = os.Symlink(filepath.Join(real, "demo.pkg"), filepath.Join(real, "link.pkg")); e == nil {
		if _, ok := installPath(real, "link.pkg"); ok {
			t.Fatal("symlink")
		}
	}
}
