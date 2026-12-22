//go:build android

// SPDX-License-Identifier: GPL-3.0-or-later
//
package main

import (
	"errors"
	"golang.org/x/sys/unix"
	"strings"
)

// Preserve the guest virtual ownership/mode metadata carried by user.* xattrs.
func copyAttrs(src, dst string) error {
	n, err := unix.Listxattr(src, nil)
	if errors.Is(err, unix.ENOTSUP) || errors.Is(err, unix.ENOSYS) {
		return nil
	}
	if err != nil {
		return err
	}
	if n == 0 {
		return nil
	}
	names := make([]byte, n)
	n, err = unix.Listxattr(src, names)
	if err != nil {
		return err
	}
	for _, name := range strings.Split(string(names[:n]), "\x00") {
		if !strings.HasPrefix(name, "user.") {
			continue
		}
		size, e := unix.Getxattr(src, name, nil)
		if e != nil {
			return e
		}
		value := make([]byte, size)
		if size > 0 {
			size, e = unix.Getxattr(src, name, value)
			if e != nil {
				return e
			}
		}
		if e = unix.Setxattr(dst, name, value[:size], 0); e != nil {
			return e
		}
	}
	return nil
}
