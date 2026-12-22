// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"crypto/pbkdf2"
	"crypto/rand"
	"crypto/sha512"
	"crypto/subtle"
	"math/big"
	"strings"
)

// RFC 5054 appendix A, 4096-bit group (generator 5).
const rfc5054Prime = `
FFFFFFFF FFFFFFFF C90FDAA2 2168C234 C4C6628B 80DC1CD1 29024E08
8A67CC74 020BBEA6 3B139B22 514A0879 8E3404DD EF9519B3 CD3A431B
302B0A6D F25F1437 4FE1356D 6D51C245 E485B576 625E7EC6 F44C42E9
A637ED6B 0BFF5CB6 F406B7ED EE386BFB 5A899FA5 AE9F2411 7C4B1FE6
49286651 ECE45B3D C2007CB8 A163BF05 98DA4836 1C55D39A 69163FA8
FD24CF5F 83655D23 DCA3AD96 1C62F356 208552BB 9ED52907 7096966D
670C354E 4ABC9804 F1746C08 CA18217C 32905E46 2E36CE3B E39E772C
180E8603 9B2783A2 EC07A28F B5C55DF0 6F4C52C9 DE2BCBF6 95581718
3995497C EA956AE5 15D22618 98FA0510 15728E5A 8AAAC42D AD33170D
04507A33 A85521AB DF1CBA64 ECFB8504 58DBEF0A 8AEA7157 5D060C7D
B3970F85 A6E1E4C7 ABF5AE8C DB0933D7 1E8C94E0 4A25619D CEE3D226
1AD2EE6B F12FFA06 D98A0864 D8760273 3EC86A64 521F2B18 177B200C
BBE11757 7A615D6C 770988C0 BAD946E2 08E24FA0 74E5AB31 43DB5BFC
E0FD108E 4B82D120 A9210801 1A723C12 A787E6D7 88719A10 BDBA5B26
99C32718 6AF4E23C 1A946834 B6150BDA 2583E9CA 2AD44CE8 DBBBC2DB
04DE8EF9 2E8EFC14 1FBECAA6 287C5947 4E6BC05D 99B2964F A090C3A2
233BA186 515BE7ED 1F612970 CEE2D7AF B81BDD76 2170481C D0069127
D5B05AA9 93B4EA98 8D8FDDC1 86FFB7DC 90A6C08F 4DF435C9 34063199
FFFFFFFF FFFFFFFF
`
const srpKey = "SRP-RFC5054-4096-SHA512-PBKDF2"

// Apple passwordserver_sasl/cyrus_sasl/plugins/srp.c, srp_generate_authdata_dict:
// PBKDF2-HMAC-SHA512(password,salt,rounds,128) is the binary password input,
// with empty username. RFC 5054 section 2.4 provides verifier construction.
// The candidate is accepted ONLY when the stored old verifier matches exactly;
// no guesses or credential fallback are used.
func srpVerifier(password string, salt []byte, rounds int) ([]byte, error) {
	prime, ok := new(big.Int).SetString(strings.Join(strings.Fields(rfc5054Prime), ""), 16)
	if !ok || prime.BitLen() != 4096 || len(salt) != 32 || rounds < 1000 || rounds > 2000000 {
		return nil, errUnsupported
	}
	p, err := pbkdf2.Key(sha512.New, password, salt, rounds, 128)
	if err != nil {
		return nil, errUnsupported
	}
	h := sha512.New()
	h.Write([]byte{':'})
	h.Write(p)
	inner := h.Sum(nil)
	h.Reset()
	h.Write(salt)
	h.Write(inner)
	exponent := new(big.Int).SetBytes(h.Sum(nil))
	verifier := new(big.Int).Exp(big.NewInt(5), exponent, prime)
	return verifier.FillBytes(make([]byte, 512)), nil
}

// Name-only edits leave every ShadowHashData byte untouched. A password change
// accepts only the seeded PBKDF2 entry and optional, exact Apple's SRP format.
func updateSRP(outer map[string]any, old, newPassword string) error {
	info, exists := outer[srpKey]
	if !exists {
		if len(outer) != 1 {
			return errUnsupported
		}
		return nil
	}
	if len(outer) != 2 {
		return errUnsupported
	}
	srp, ok := info.(map[string]any)
	if !ok || len(srp) != 3 {
		return errUnsupported
	}
	salt, okSalt := srp["salt"].([]byte)
	verifier, okVerifier := srp["verifier"].([]byte)
	rounds := number(srp["iterations"])
	if !okSalt || !okVerifier || len(salt) != 32 || len(verifier) != 512 || rounds < 1000 {
		return errUnsupported
	}
	got, err := srpVerifier(old, salt, rounds)
	if err != nil {
		return err
	}
	if subtle.ConstantTimeCompare(got, verifier) != 1 {
		return errSRP
	}
	fresh := make([]byte, 32)
	if _, err = rand.Read(fresh); err != nil {
		return err
	}
	v, err := srpVerifier(newPassword, fresh, iterations)
	if err != nil {
		return err
	}
	outer[srpKey] = map[string]any{"salt": fresh, "verifier": v, "iterations": iterations}
	return nil
}
