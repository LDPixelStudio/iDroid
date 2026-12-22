// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"errors"
	"github.com/blacktop/go-plist"
	"os"
	"testing"
)

func TestAppleSRPVector(t *testing.T) {
	salt := make([]byte, 32)
	for i := range salt {
		salt[i] = byte(i)
	}
	v, err := srpVerifier("fixture-old-password", salt, 46082)
	if err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(v)
	// Independently calculated with .NET SHA512/PBKDF2/BigInteger.ModPow.
	if hex.EncodeToString(sum[:]) != "c0ddc063001065366a50959b5520b991a1aae6b520ad6aa2bc6055de492b0b06" {
		t.Fatal("SRP vector mismatch")
	}
}
func addSRP(t *testing.T, p string, incorrect bool) {
	t.Helper()
	user, err := readDict(p)
	if err != nil {
		t.Fatal(err)
	}
	outer, _, _, _, err := shadow(user)
	if err != nil {
		t.Fatal(err)
	}
	salt := make([]byte, 32)
	for i := range salt {
		salt[i] = byte(i)
	}
	v, err := srpVerifier("fixture-old-password", salt, 46082)
	if err != nil {
		t.Fatal(err)
	}
	if incorrect {
		v[0] ^= 1
	}
	outer[srpKey] = map[string]any{"salt": salt, "verifier": v, "iterations": 46082}
	raw, err := plist.Marshal(outer, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	user["ShadowHashData"] = [][]byte{raw}
	b, err := plist.Marshal(user, plist.BinaryFormat)
	if err != nil {
		t.Fatal(err)
	}
	if err = os.WriteFile(p, b, 0600); err != nil {
		t.Fatal(err)
	}
}
func TestPostBootRecordUpdatesBothVerifiers(t *testing.T) {
	r, p, _ := fixture(t)
	addSRP(t, p, false)
	u, err := readDict(p)
	if err != nil {
		t.Fatal(err)
	}
	oldBlob, _ := records(u["ShadowHashData"])
	if err = update(r, request{"Visible Name", "fixture-old-password", ""}); err != nil {
		t.Fatal(err)
	}
	u, err = readDict(p)
	if err != nil {
		t.Fatal(err)
	}
	blob, _ := records(u["ShadowHashData"])
	if string(oldBlob) != string(blob) {
		t.Fatal("name-only edit touched verifier")
	}
	if err = update(r, request{"", "fixture-old-password", "fixture-new-password"}); err != nil {
		t.Fatal(err)
	}
	u, err = readDict(p)
	if err != nil {
		t.Fatal(err)
	}
	outer, _, _, _, err := shadow(u)
	if err != nil {
		t.Fatal(err)
	}
	srp := outer[srpKey].(map[string]any)
	salt := srp["salt"].([]byte)
	rounds := number(srp["iterations"])
	expected := srp["verifier"].([]byte)
	got, err := srpVerifier("fixture-new-password", salt, rounds)
	if err != nil {
		t.Fatal(err)
	}
	if subtle.ConstantTimeCompare(got, expected) != 1 {
		t.Fatal("new SRP verifier mismatch")
	}
	if !errors.Is(update(r, request{"Again", "fixture-old-password", ""}), errPassword) {
		t.Fatal("old password still accepted")
	}
	if err = update(r, request{"Again", "fixture-new-password", ""}); err != nil {
		t.Fatal(err)
	}
}
func TestSRPMismatchLeavesAccountUntouched(t *testing.T) {
	r, p, b := fixture(t)
	addSRP(t, p, true)
	before, oldBanner := contents(t, p), contents(t, b)
	if !errors.Is(update(r, request{"Not changed", "fixture-old-password", "fixture-new-password"}), errSRP) {
		t.Fatal("mismatched SRP not rejected")
	}
	if contents(t, p) != before || contents(t, b) != oldBanner {
		t.Fatal("mismatched record changed")
	}
}
