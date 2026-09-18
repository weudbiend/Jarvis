package httpapi

import (
	"context"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/auth"
)

type contextKey string

const userIDKey contextKey = "jarvis.user_id"

// authenticate rejects anything without a valid session token.
func (s *Server) authenticate(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		header := r.Header.Get("Authorization")
		if !strings.HasPrefix(header, "Bearer ") {
			writeError(w, http.StatusUnauthorized, "unauthorized", "Missing session token")
			return
		}
		claims, err := s.tokens.Parse(strings.TrimPrefix(header, "Bearer "))
		if err != nil {
			code := "unauthorized"
			if err == auth.ErrExpiredToken {
				code = "token_expired"
			}
			writeError(w, http.StatusUnauthorized, code, "Session is no longer valid")
			return
		}
		next(w, r.WithContext(context.WithValue(r.Context(), userIDKey, claims.UserID)))
	}
}

// rateLimit applies the per-user (or per-IP, when anonymous) request budget.
func (s *Server) rateLimit(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		key := userID(r.Context())
		if key == "" {
			key = clientIP(r)
		}
		allowed, err := s.limiter.Allow(r.Context(), key)
		if err != nil {
			s.logger.Warn("rate limiter unavailable", slog.String("error", err.Error()))
		}
		if !allowed {
			w.Header().Set("Retry-After", "60")
			writeError(w, http.StatusTooManyRequests, "rate_limited", "Too many requests, slow down")
			return
		}
		next(w, r)
	}
}

func (s *Server) withRecovery(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if recovered := recover(); recovered != nil {
				s.logger.Error("panic serving request",
					slog.String("path", r.URL.Path),
					slog.Any("panic", recovered))
				writeError(w, http.StatusInternalServerError, "internal", "Something went wrong")
			}
		}()
		next.ServeHTTP(w, r)
	})
}

func (s *Server) withLogging(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		recorder := &statusRecorder{ResponseWriter: w, status: http.StatusOK}
		next.ServeHTTP(recorder, r)

		// Paths and statuses only: request bodies can contain user speech.
		s.logger.Info("request",
			slog.String("method", r.Method),
			slog.String("path", r.URL.Path),
			slog.Int("status", recorder.status),
			slog.Duration("took", time.Since(start)))
	})
}

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (r *statusRecorder) WriteHeader(status int) {
	r.status = status
	r.ResponseWriter.WriteHeader(status)
}

// Flush passes a flush down to the socket.
//
// Embedding an interface satisfies the compiler but not a type assertion: a
// handler asking whether its writer is an http.Flusher asks about this
// wrapper, and the answer used to be no. That is not a missing nicety — the
// streaming assistant endpoint refused every request with a 500 because of it,
// and said nothing in the log, so the phone reported a server error for each
// turn while the server looked healthy.
func (r *statusRecorder) Flush() {
	if flusher, ok := r.ResponseWriter.(http.Flusher); ok {
		flusher.Flush()
	}
}

// Unwrap hands http.ResponseController the writer underneath, so everything
// this recorder does not implement itself still reaches the real connection.
func (r *statusRecorder) Unwrap() http.ResponseWriter { return r.ResponseWriter }

func userID(ctx context.Context) string {
	value, _ := ctx.Value(userIDKey).(string)
	return value
}

func clientIP(r *http.Request) string {
	if forwarded := r.Header.Get("X-Forwarded-For"); forwarded != "" {
		if comma := strings.IndexByte(forwarded, ','); comma > 0 {
			return strings.TrimSpace(forwarded[:comma])
		}
		return strings.TrimSpace(forwarded)
	}
	host := r.RemoteAddr
	if colon := strings.LastIndexByte(host, ':'); colon > 0 {
		return host[:colon]
	}
	return host
}
