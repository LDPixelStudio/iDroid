// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"golang.org/x/sys/unix"
	"os"
	"strings"
)

// Keep guest metadata on the replaced cache; the Android SELinux label is
// inherited naturally in the same directory.
func copyAttrs(path string, tmp *os.File) error {
	n, e := unix.Listxattr(path, nil)
	if e != nil {
		return e
	}
	if n == 0 {
		return nil
	}
	b := make([]byte, n)
	n, e = unix.Listxattr(path, b)
	if e != nil {
		return e
	}
	for _, name := range strings.Split(string(b[:n]), "\x00") {
		if !strings.HasPrefix(name, "user.") {
			continue
		}
		size, e := unix.Getxattr(path, name, nil)
		if e != nil {
			return e
		}
		v := make([]byte, size)
		size, e = unix.Getxattr(path, name, v)
		if e != nil {
			return e
		}
		if e = unix.Fsetxattr(int(tmp.Fd()), name, v[:size], 0); e != nil {
			return e
		}
	}
	return nil
}
