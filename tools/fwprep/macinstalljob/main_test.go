// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"github.com/blacktop/go-plist"
	"os"
	"path/filepath"
	"reflect"
	"testing"
)

func TestRoundtrip(t *testing.T) {
	r := t.TempDir()
	p := filepath.Join(r, filepath.FromSlash(cache))
	if e := os.MkdirAll(filepath.Dir(p), 0700); e != nil {
		t.Fatal(e)
	}
	if e := os.MkdirAll(filepath.Dir(filepath.Join(r, filepath.FromSlash(key[1:]))), 0700); e != nil {
		t.Fatal(e)
	}
	bpath := filepath.Join(r, filepath.FromSlash(program[1:]))
	if e := os.MkdirAll(filepath.Dir(bpath), 0700); e != nil {
		t.Fatal(e)
	}
	if e := os.WriteFile(bpath, []byte("fixture"), 0700); e != nil {
		t.Fatal(e)
	}
	orig := map[string]any{"LaunchDaemons": map[string]any{"existing": map[string]any{"Label": "existing", "RunAtLoad": true}}, "Other": "untouched"}
	raw, e := plist.Marshal(orig, plist.BinaryFormat)
	if e != nil {
		t.Fatal(e)
	}
	if e = os.WriteFile(p, raw, 0600); e != nil {
		t.Fatal(e)
	}
	if e = syncJob(r, true); e != nil {
		t.Fatal(e)
	}
	if e = syncJob(r, true); e != nil {
		t.Fatal(e)
	}
	var got map[string]any
	raw, e = os.ReadFile(p)
	if e != nil {
		t.Fatal(e)
	}
	if _, e = plist.Unmarshal(raw, &got); e != nil {
		t.Fatal(e)
	}
	if !reflect.DeepEqual(got["LaunchDaemons"].(map[string]any)[key], job()) {
		t.Fatal("missing exact job")
	}
	if a, e := os.ReadFile(filepath.Join(r, filepath.FromSlash(key[1:]))); e != nil || !sameJob(a) {
		t.Fatal("missing agent")
	}
	if e = syncJob(r, false); e != nil {
		t.Fatal(e)
	}
	raw, e = os.ReadFile(p)
	if e != nil {
		t.Fatal(e)
	}
	if _, e = plist.Unmarshal(raw, &got); e != nil {
		t.Fatal(e)
	}
	if _, e := os.Stat(filepath.Join(r, filepath.FromSlash(key[1:]))); !os.IsNotExist(e) {
		t.Fatal("agent not removed")
	}
	if !reflect.DeepEqual(got, orig) {
		t.Fatal("other entry changed")
	}
}
func TestRefusesForeignJob(t *testing.T) {
	r := t.TempDir()
	p := filepath.Join(r, filepath.FromSlash(cache))
	os.MkdirAll(filepath.Dir(p), 0700)
	raw, _ := plist.Marshal(map[string]any{"LaunchDaemons": map[string]any{key: map[string]any{"Label": "different"}}}, plist.BinaryFormat)
	os.WriteFile(p, raw, 0600)
	if syncJob(r, false) == nil {
		t.Fatal("removed foreign job")
	}
}
