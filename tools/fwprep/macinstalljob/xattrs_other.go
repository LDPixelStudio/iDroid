//go:build !android

// SPDX-License-Identifier: GPL-3.0-or-later
//
package main

import "os"

func copyAttrs(_ string, _ *os.File) error { return nil }
