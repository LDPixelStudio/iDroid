// SPDX-License-Identifier: GPL-3.0-or-later
// Optional offline registration of only our own Aqua job. Never runs guest code.
package main

import (
	"bytes"
	"errors"
	"fmt"
	"github.com/blacktop/go-plist"
	"os"
	"path/filepath"
	"reflect"
)

const key = "/System/Library/LaunchAgents/dev.idroid.mac-install-ui.plist"
const program = "/usr/libexec/idroid-mac-install"
const cache = "System/Library/xpc/launchd.plist"

func job() map[string]any {
	return map[string]any{"Label": "dev.idroid.mac-install-ui", "ProgramArguments": []any{program}, "LimitLoadToSessionType": "Aqua", "RunAtLoad": true}
}
func confined(root, rel string, missing bool) (string, error) {
	path := filepath.Join(root, filepath.FromSlash(rel))
	for p := path; ; p = filepath.Dir(p) {
		st, e := os.Lstat(p)
		if e != nil {
			if p != path || !missing || !os.IsNotExist(e) {
				return "", e
			}
		} else {
			if st.Mode()&os.ModeSymlink != 0 {
				return "", errors.New("symlink")
			}
			if p == path && !st.Mode().IsRegular() {
				return "", errors.New("not regular")
			}
			if p != path && !st.IsDir() {
				return "", errors.New("not directory")
			}
		}
		if p == root {
			break
		}
		if filepath.Dir(p) == p {
			return "", errors.New("not confined")
		}
	}
	return path, nil
}
func atomic(path string, data []byte, mode os.FileMode, preserve bool) error {
	tmp, e := os.CreateTemp(filepath.Dir(path), ".idroid-install-cache-")
	if e != nil {
		return e
	}
	defer os.Remove(tmp.Name())
	defer tmp.Close()
	if e = tmp.Chmod(mode); e != nil {
		return e
	}
	if preserve {
		if e = copyAttrs(path, tmp); e != nil {
			return e
		}
	}
	if _, e = tmp.Write(data); e != nil {
		return e
	}
	if e = tmp.Sync(); e != nil {
		return e
	}
	if e = tmp.Close(); e != nil {
		return e
	}
	return os.Rename(tmp.Name(), path)
}
func sameJob(raw []byte) bool {
	var d map[string]any
	_, e := plist.Unmarshal(raw, &d)
	return e == nil && reflect.DeepEqual(d, job())
}
func syncJob(root string, enable bool) error {
	root, e := filepath.Abs(root)
	if e != nil {
		return e
	}
	path, e := confined(root, cache, false)
	if e != nil {
		return e
	}
	if enable {
		if _, e = confined(root, program[1:], false); e != nil {
			return e
		}
	}
	st, e := os.Stat(path)
	if e != nil || st.Size() > 64<<20 {
		return errors.New("invalid cache")
	}
	raw, e := os.ReadFile(path)
	if e != nil {
		return e
	}
	var doc map[string]any
	if _, e = plist.Unmarshal(raw, &doc); e != nil {
		return e
	}
	jobs, ok := doc["LaunchDaemons"].(map[string]any)
	if !ok {
		return errors.New("unknown cache")
	}
	old, ex := jobs[key]
	if ex && !reflect.DeepEqual(old, job()) {
		return errors.New("unexpected existing job")
	}
	agentPath, e := confined(root, key[1:], true)
	if e != nil {
		return e
	}
	oldAgent, ae := os.ReadFile(agentPath)
	agentExists := ae == nil
	if ae != nil && !os.IsNotExist(ae) {
		return ae
	}
	if agentExists && !sameJob(oldAgent) {
		return errors.New("unexpected agent")
	}
	if enable == ex && enable == agentExists {
		return nil
	}
	if enable {
		jobs[key] = job()
	} else {
		delete(jobs, key)
	}
	out, e := plist.Marshal(doc, plist.BinaryFormat)
	if e != nil {
		return e
	}
	var decoded map[string]any
	if _, e = plist.Unmarshal(out, &decoded); e != nil || !reflect.DeepEqual(decoded, doc) {
		return errors.New("cache roundtrip")
	}
	current, e := os.ReadFile(path)
	if e != nil || !bytes.Equal(current, raw) {
		return errors.New("cache changed")
	}
	// The plist must also exist at the normal Aqua LaunchAgents path.
	// Remove only an exact own agent; on a failed cache write restore what we changed.
	if enable && !agentExists {
		b, e := plist.Marshal(job(), plist.XMLFormat)
		if e != nil {
			return e
		}
		if e = atomic(agentPath, b, 0644, false); e != nil {
			return e
		}
	} else if !enable && agentExists {
		if e = os.Remove(agentPath); e != nil {
			return e
		}
	}
	if e = atomic(path, out, st.Mode().Perm(), true); e != nil {
		if enable && !agentExists {
			_ = os.Remove(agentPath)
		}
		if !enable && agentExists {
			_ = atomic(agentPath, oldAgent, 0644, false)
		}
		return e
	}
	return nil
}
func main() {
	if len(os.Args) != 3 || (os.Args[2] != "on" && os.Args[2] != "off") {
		os.Exit(2)
	}
	if e := syncJob(os.Args[1], os.Args[2] == "on"); e != nil {
		fmt.Fprintln(os.Stderr, "installer job registration failed")
		os.Exit(1)
	}
}
