package httpapi

import (
	"errors"
	"net/http"
	"net/mail"
	"strings"

	"github.com/weudbiend/jarvis/backend/internal/auth"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

type authRequest struct {
	Email    string `json:"email"`
	Password string `json:"password"`
}

type userResponse struct {
	ID          string `json:"id"`
	Email       string `json:"email"`
	Plan        string `json:"plan"`
	ActiveUntil *int64 `json:"active_until,omitempty"`
	Beta        bool   `json:"beta"`
}

type authResponse struct {
	AccessToken string       `json:"access_token"`
	ExpiresAt   int64        `json:"expires_at"`
	User        userResponse `json:"user"`
}

func (s *Server) handleRegister(w http.ResponseWriter, r *http.Request) {
	var request authRequest
	if !decodeJSON(w, r, &request) {
		return
	}
	email := strings.TrimSpace(strings.ToLower(request.Email))
	if _, err := mail.ParseAddress(email); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_email", "That email address is not valid")
		return
	}

	hash, err := auth.HashPassword(request.Password)
	if err != nil {
		writeError(w, http.StatusBadRequest, "weak_password", err.Error())
		return
	}

	user, err := s.store.CreateUser(r.Context(), email, hash)
	if err != nil {
		if errors.Is(err, store.ErrEmailTaken) {
			writeError(w, http.StatusConflict, "email_taken", "That email is already registered")
			return
		}
		s.logger.Error("create user failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "Could not create the account")
		return
	}
	s.issueSession(w, user)
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	var request authRequest
	if !decodeJSON(w, r, &request) {
		return
	}

	user, err := s.store.UserByEmail(r.Context(), strings.TrimSpace(request.Email))
	if err != nil || !auth.CheckPassword(user.PasswordHash, request.Password) {
		// One message for both cases: do not reveal which emails exist.
		writeError(w, http.StatusUnauthorized, "invalid_credentials", "Wrong email or password")
		return
	}
	s.issueSession(w, user)
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	// Tokens are stateless and short-lived; the client discards its copy.
	writeJSON(w, http.StatusOK, map[string]string{"status": "signed_out"})
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request) {
	user, err := s.store.UserByID(r.Context(), userID(r.Context()))
	if err != nil {
		writeError(w, http.StatusNotFound, "not_found", "Account not found")
		return
	}
	writeJSON(w, http.StatusOK, toUserResponse(user))
}

func (s *Server) handleDeleteAccount(w http.ResponseWriter, r *http.Request) {
	if err := s.store.DeleteUser(r.Context(), userID(r.Context())); err != nil {
		s.logger.Error("delete account failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "Could not delete the account")
		return
	}
	// Memory and usage rows are removed by the cascade (README §56).
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) issueSession(w http.ResponseWriter, user store.User) {
	token, expiresAt, err := s.tokens.Issue(user.ID)
	if err != nil {
		s.logger.Error("issue token failed", "error", err.Error())
		writeError(w, http.StatusInternalServerError, "internal", "Could not start a session")
		return
	}
	writeJSON(w, http.StatusOK, authResponse{
		AccessToken: token,
		ExpiresAt:   expiresAt,
		User:        toUserResponse(user),
	})
}

func toUserResponse(user store.User) userResponse {
	response := userResponse{
		ID:    user.ID,
		Email: user.Email,
		Plan:  user.Plan,
		Beta:  user.Plan == "beta",
	}
	if user.ActiveUntil != nil {
		millis := user.ActiveUntil.UnixMilli()
		response.ActiveUntil = &millis
	}
	return response
}
