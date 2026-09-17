// Package adminui is the operator panel: who uses JARVIS, how many tokens they
// spend, and what it costs (master instruction §35).
//
// It is deliberately a separate package from the device API. An operator is not
// a JARVIS user; the two never share a login surface, a cookie or a token type.
package adminui

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"errors"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"time"
)

var errInvalidSession = errors.New("invalid session")

const (
	sessionCookie = "jarvis_admin_session"
	csrfCookie    = "jarvis_admin_csrf"
	sessionTTL    = 8 * time.Hour
)

// session is a signed cookie: no server-side table, but still revocable.
//
// passwordChangedAt is carried in the payload and re-checked on every request,
// so changing the password (or the username) logs out every other session.
type session struct {
	adminID           string
	passwordChangedAt int64
	expiresAt         int64
}

func (s *Server) issueSession(w http.ResponseWriter, adminID string, passwordChangedAt time.Time) {
	value := encodeSession(s.secret, session{
		adminID:           adminID,
		passwordChangedAt: passwordChangedAt.Unix(),
		expiresAt:         time.Now().Add(sessionTTL).Unix(),
	})
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookie,
		Value:    value,
		Path:     "/admin",
		HttpOnly: true,
		Secure:   s.secureCookies,
		SameSite: http.SameSiteStrictMode,
		MaxAge:   int(sessionTTL.Seconds()),
	})
}

func (s *Server) clearSession(w http.ResponseWriter) {
	for _, name := range []string{sessionCookie, csrfCookie} {
		http.SetCookie(w, &http.Cookie{
			Name:     name,
			Value:    "",
			Path:     "/admin",
			HttpOnly: name == sessionCookie,
			Secure:   s.secureCookies,
			SameSite: http.SameSiteStrictMode,
			MaxAge:   -1,
		})
	}
}

func (s *Server) readSession(r *http.Request) (session, error) {
	cookie, err := r.Cookie(sessionCookie)
	if err != nil {
		return session{}, errInvalidSession
	}
	return decodeSession(s.secret, cookie.Value)
}

func encodeSession(secret []byte, value session) string {
	payload := fmt.Sprintf("%s|%d|%d", value.adminID, value.passwordChangedAt, value.expiresAt)
	encoded := base64.RawURLEncoding.EncodeToString([]byte(payload))
	return encoded + "." + sign(secret, encoded)
}

func decodeSession(secret []byte, raw string) (session, error) {
	encoded, signature, found := strings.Cut(raw, ".")
	if !found {
		return session{}, errInvalidSession
	}
	if !hmac.Equal([]byte(signature), []byte(sign(secret, encoded))) {
		return session{}, errInvalidSession
	}
	payload, err := base64.RawURLEncoding.DecodeString(encoded)
	if err != nil {
		return session{}, errInvalidSession
	}
	parts := strings.Split(string(payload), "|")
	if len(parts) != 3 {
		return session{}, errInvalidSession
	}
	changedAt, err := strconv.ParseInt(parts[1], 10, 64)
	if err != nil {
		return session{}, errInvalidSession
	}
	expiresAt, err := strconv.ParseInt(parts[2], 10, 64)
	if err != nil {
		return session{}, errInvalidSession
	}
	if time.Now().Unix() >= expiresAt {
		return session{}, errInvalidSession
	}
	return session{adminID: parts[0], passwordChangedAt: changedAt, expiresAt: expiresAt}, nil
}

func sign(secret []byte, value string) string {
	mac := hmac.New(sha256.New, secret)
	mac.Write([]byte(value))
	return base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
}

// --------------------------------------------------------------------- CSRF

// csrfToken issues (or reuses) a random token kept in a cookie; every form
// submits it back and the two are compared. A cross-site form cannot read the
// cookie, so it cannot produce a matching field.
func (s *Server) csrfToken(w http.ResponseWriter, r *http.Request) string {
	if cookie, err := r.Cookie(csrfCookie); err == nil && len(cookie.Value) >= 16 {
		return cookie.Value
	}
	token := randomToken(24)
	http.SetCookie(w, &http.Cookie{
		Name:     csrfCookie,
		Value:    token,
		Path:     "/admin",
		HttpOnly: false,
		Secure:   s.secureCookies,
		SameSite: http.SameSiteStrictMode,
		MaxAge:   int(sessionTTL.Seconds()),
	})
	return token
}

func (s *Server) checkCSRF(r *http.Request) bool {
	cookie, err := r.Cookie(csrfCookie)
	if err != nil || cookie.Value == "" {
		return false
	}
	return hmac.Equal([]byte(cookie.Value), []byte(r.FormValue("csrf_token")))
}
