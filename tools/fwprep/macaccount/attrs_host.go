//go:build !android

// SPDX-License-Identifier: GPL-3.0-or-later
//
package main

// Host builds exist only for tests on synthetic records; Android preserves xattrs.
func copyAttrs(string, string) error { return nil }
