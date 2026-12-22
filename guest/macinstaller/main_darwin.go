// SPDX-License-Identifier: GPL-3.0-or-later
// User-session helper. It opens only selected local installer documents through
// LaunchServices; never runs shell commands, elevates, or bypasses verification.
package main

import (
	"context"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"time"

	"golang.org/x/sys/unix"
)

const home = "/Users/darwin"
const sock = home + "/Library/.idroid-install-ui"

func hostPeer(c *net.UnixConn) bool {
	raw, e := c.SyscallConn()
	if e != nil {
		return false
	}
	allowed := false
	if e = raw.Control(func(fd uintptr) {
		// Same host-vs-guest test as guest/panel/mac-input.c.
		_, err := unix.GetsockoptInt(int(fd), unix.SOL_LOCAL, unix.LOCAL_PEERPID)
		allowed = err == unix.ESRCH
	}); e != nil {
		return false
	}
	return allowed
}

func serve(c *net.UnixConn) {
	defer c.Close()
	if !hostPeer(c) {
		return
	}
	_ = c.SetDeadline(time.Now().Add(13 * time.Second))
	name, ok := readName(c)
	if !ok {
		_, _ = c.Write([]byte{'N'})
		return
	}
	p, ok := installPath(filepath.Join(home, "Downloads"), name)
	if !ok {
		_, _ = c.Write([]byte{'N'})
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 9*time.Second)
	defer cancel()
	// No shell, no options from the caller, no silent installation or credential use.
	if e := exec.CommandContext(ctx, "/usr/bin/open", p).Run(); e != nil {
		_, _ = c.Write([]byte{'E'})
		return
	}
	_, _ = c.Write([]byte{'O'})
}

func main() {
	if os.Getuid() != 501 {
		return
	}
	unix.Umask(0077)
	if st, err := os.Lstat(sock); err == nil {
		if st.Mode()&os.ModeSocket == 0 {
			return
		}
		if c, e := net.DialTimeout("unix", sock, 250*time.Millisecond); e == nil {
			c.Close()
			return
		}
		if e := os.Remove(sock); e != nil {
			return
		}
	} else if !os.IsNotExist(err) {
		return
	}
	l, e := net.ListenUnix("unix", &net.UnixAddr{Name: sock, Net: "unix"})
	if e != nil {
		return
	}
	defer l.Close()
	for {
		c, e := l.AcceptUnix()
		if e != nil {
			return
		}
		serve(c)
	}
}
