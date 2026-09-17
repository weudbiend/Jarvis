package adminui

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/auth"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

// Store is the slice of persistence the panel needs. Declaring it here keeps the
// panel honest about what it touches — it reads usage, and it only writes admin
// credentials.
type Store interface {
	AdminCount(ctx context.Context) (int, error)
	CreateAdmin(ctx context.Context, username, passwordHash string) (store.Admin, error)
	AdminByUsername(ctx context.Context, username string) (store.Admin, error)
	AdminByID(ctx context.Context, id string) (store.Admin, error)
	TouchAdminLogin(ctx context.Context, id string) error
	UpdateAdminCredentials(ctx context.Context, id, username, passwordHash string) error

	Overview(ctx context.Context) (store.Overview, error)
	UserUsageRows(ctx context.Context, limit, offset int) ([]store.UserUsage, error)
	DailyUsageSeries(ctx context.Context, days int) ([]store.DailyUsage, error)
}

// Limiter is the login brute-force guard (master instruction §36, §64).
type Limiter interface {
	Allow(ctx context.Context, key string) (bool, error)
}

type Server struct {
	store         Store
	limiter       Limiter
	logger        *slog.Logger
	secret        []byte
	secureCookies bool
	templates     templateSet
}

func New(dataStore Store, limiter Limiter, secret []byte, secureCookies bool, logger *slog.Logger) (*Server, error) {
	templates, err := parseTemplates()
	if err != nil {
		return nil, err
	}
	// The panel's cookie signature is derived from the API secret rather than
	// reusing it directly, so an API token can never be replayed as a session.
	derived := auth.Derive(secret, "jarvis-admin-panel")
	return &Server{
		store:         dataStore,
		limiter:       limiter,
		logger:        logger,
		secret:        derived,
		secureCookies: secureCookies,
		templates:     templates,
	}, nil
}

// Handler mounts the panel under /admin.
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("GET /admin/login", s.handleLoginForm)
	mux.HandleFunc("POST /admin/login", s.handleLogin)
	mux.HandleFunc("POST /admin/logout", s.handleLogout)

	mux.HandleFunc("GET /admin", s.requireAdmin(s.handleDashboard))
	mux.HandleFunc("GET /admin/", s.requireAdmin(s.handleDashboard))
	mux.HandleFunc("GET /admin/users", s.requireAdmin(s.handleUsers))
	mux.HandleFunc("GET /admin/settings", s.requireAdmin(s.handleSettingsForm))
	mux.HandleFunc("POST /admin/settings", s.requireAdmin(s.handleSettingsSave))

	return s.noStore(mux)
}

// EnsureAdmin creates the first operator account from configuration.
//
// Credentials come from the environment, never from a committed file and never
// from a generated value printed into the log (master instruction §39, §48).
func EnsureAdmin(ctx context.Context, dataStore Store, username, password string, logger *slog.Logger) error {
	count, err := dataStore.AdminCount(ctx)
	if err != nil {
		return err
	}
	if count > 0 {
		return nil
	}
	if username == "" || password == "" {
		logger.Warn("no admin account exists and JARVIS_ADMIN_USERNAME/JARVIS_ADMIN_PASSWORD are unset; " +
			"the operator panel will refuse every login until they are configured")
		return nil
	}
	hash, err := auth.HashPassword(password)
	if err != nil {
		return err
	}
	if _, err := dataStore.CreateAdmin(ctx, strings.ToLower(username), hash); err != nil {
		return err
	}
	logger.Info("created the first admin account", slog.String("username", strings.ToLower(username)))
	return nil
}

// ------------------------------------------------------------- middleware ---

type adminKey struct{}

func (s *Server) requireAdmin(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		value, err := s.readSession(r)
		if err != nil {
			s.redirectToLogin(w, r)
			return
		}
		admin, err := s.store.AdminByID(r.Context(), value.adminID)
		if err != nil {
			s.redirectToLogin(w, r)
			return
		}
		// A credential change invalidates sessions issued before it.
		if admin.PasswordChangedAt.Unix() != value.passwordChangedAt {
			s.clearSession(w)
			s.redirectToLogin(w, r)
			return
		}
		next(w, r.WithContext(context.WithValue(r.Context(), adminKey{}, admin)))
	}
}

func currentAdmin(r *http.Request) store.Admin {
	admin, _ := r.Context().Value(adminKey{}).(store.Admin)
	return admin
}

func (s *Server) redirectToLogin(w http.ResponseWriter, r *http.Request) {
	http.Redirect(w, r, "/admin/login", http.StatusSeeOther)
}

// noStore keeps usage figures out of browser and proxy caches.
func (s *Server) noStore(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store, max-age=0")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Content-Security-Policy",
			"default-src 'none'; style-src 'unsafe-inline'; img-src data:; form-action 'self'; base-uri 'none'")
		next.ServeHTTP(w, r)
	})
}

func (s *Server) render(w http.ResponseWriter, page string, data any) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	if err := s.renderPage(w, page, data); err != nil {
		// The status line is already sent, so all that is left is a log line.
		s.logger.Error("render failed", slog.String("page", page), slog.String("error", err.Error()))
	}
}

func randomToken(bytes int) string {
	buffer := make([]byte, bytes)
	if _, err := rand.Read(buffer); err != nil {
		// crypto/rand failing is not survivable for a security token.
		panic("adminui: no entropy available: " + err.Error())
	}
	return base64.RawURLEncoding.EncodeToString(buffer)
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

var errRateLimited = errors.New("too many attempts")

func (s *Server) allowLogin(ctx context.Context, key string) error {
	if s.limiter == nil {
		return nil
	}
	allowed, err := s.limiter.Allow(ctx, "admin-login:"+key)
	if err != nil {
		s.logger.Warn("admin login limiter unavailable", slog.String("error", err.Error()))
		return nil
	}
	if !allowed {
		return errRateLimited
	}
	return nil
}

func humanTime(value *time.Time) string {
	if value == nil {
		return "—"
	}
	return value.UTC().Format("2006-01-02 15:04")
}
