package auth

import (
	"testing"
	"time"
)

func TestIssueAndParse(t *testing.T) {
	issuer := NewTokenIssuer([]byte("0123456789abcdef0123456789abcdef"), time.Hour)

	token, expiresAt, err := issuer.Issue("user-1")
	if err != nil {
		t.Fatalf("issue: %v", err)
	}
	if expiresAt <= time.Now().UnixMilli() {
		t.Fatalf("expiry should be in the future, got %d", expiresAt)
	}

	claims, err := issuer.Parse(token)
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if claims.UserID != "user-1" {
		t.Fatalf("want user-1, got %q", claims.UserID)
	}
}

func TestParseRejectsForeignSignature(t *testing.T) {
	issuer := NewTokenIssuer([]byte("0123456789abcdef0123456789abcdef"), time.Hour)
	attacker := NewTokenIssuer([]byte("ffffffffffffffffffffffffffffffff"), time.Hour)

	token, _, err := attacker.Issue("user-1")
	if err != nil {
		t.Fatalf("issue: %v", err)
	}
	if _, err := issuer.Parse(token); err == nil {
		t.Fatal("a token signed with another secret must be rejected")
	}
}

func TestParseRejectsExpiredToken(t *testing.T) {
	issuer := NewTokenIssuer([]byte("0123456789abcdef0123456789abcdef"), -time.Minute)

	token, _, err := issuer.Issue("user-1")
	if err != nil {
		t.Fatalf("issue: %v", err)
	}
	if _, err := issuer.Parse(token); err != ErrExpiredToken {
		t.Fatalf("want ErrExpiredToken, got %v", err)
	}
}

func TestPasswordHashing(t *testing.T) {
	hash, err := HashPassword("correct horse7")
	if err != nil {
		t.Fatalf("hash: %v", err)
	}
	if hash == "correct horse7" {
		t.Fatal("the password must not be stored in plaintext")
	}
	if !CheckPassword(hash, "correct horse7") {
		t.Fatal("the correct password should verify")
	}
	if CheckPassword(hash, "wrong password1") {
		t.Fatal("a wrong password must not verify")
	}
}

func TestWeakPasswordsAreRejected(t *testing.T) {
	for _, password := range []string{"", "short1", "alllettersnodigits", "12345678"} {
		if _, err := HashPassword(password); err == nil {
			t.Fatalf("password %q should have been rejected", password)
		}
	}
}
