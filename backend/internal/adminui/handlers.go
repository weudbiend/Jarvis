package adminui

import (
	"errors"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/auth"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

type pageData struct {
	Title     string
	Admin     store.Admin
	CSRFToken string
	Error     string
	Notice    string
}

// ----------------------------------------------------------------- login ----

type loginPage struct {
	pageData
	Username string
}

func (s *Server) handleLoginForm(w http.ResponseWriter, r *http.Request) {
	if _, err := s.readSession(r); err == nil {
		http.Redirect(w, r, "/admin", http.StatusSeeOther)
		return
	}
	s.render(w, "login", loginPage{
		pageData: pageData{Title: "Sign in", CSRFToken: s.csrfToken(w, r)},
	})
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad request", http.StatusBadRequest)
		return
	}
	token := s.csrfToken(w, r)
	if !s.checkCSRF(r) {
		s.render(w, "login", loginPage{pageData: pageData{
			Title:     "Sign in",
			CSRFToken: token,
			Error:     "Your session expired. Try again.",
		}})
		return
	}

	username := strings.ToLower(strings.TrimSpace(r.FormValue("username")))
	password := r.FormValue("password")

	if err := s.allowLogin(r.Context(), clientIP(r)); err != nil {
		w.WriteHeader(http.StatusTooManyRequests)
		s.render(w, "login", loginPage{pageData: pageData{
			Title:     "Sign in",
			CSRFToken: token,
			Error:     "Too many attempts. Wait a minute and try again.",
		}})
		return
	}

	admin, err := s.store.AdminByUsername(r.Context(), username)
	if err != nil || !auth.CheckPassword(admin.PasswordHash, password) {
		// One message for both cases, and the attempt is logged without the
		// credentials themselves (master instruction §39).
		s.logger.Warn("failed admin login",
			slog.String("ip", clientIP(r)),
			slog.String("username", username))
		w.WriteHeader(http.StatusUnauthorized)
		s.render(w, "login", loginPage{
			pageData: pageData{Title: "Sign in", CSRFToken: token, Error: "Wrong username or password."},
			Username: username,
		})
		return
	}

	if err := s.store.TouchAdminLogin(r.Context(), admin.ID); err != nil {
		s.logger.Warn("could not record the login time", slog.String("error", err.Error()))
	}
	s.issueSession(w, admin.ID, admin.PasswordChangedAt)
	http.Redirect(w, r, "/admin", http.StatusSeeOther)
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	s.clearSession(w)
	http.Redirect(w, r, "/admin/login", http.StatusSeeOther)
}

// ------------------------------------------------------------- dashboard ----

type dashboardPage struct {
	pageData
	Overview store.Overview
	Chart    chart
	Top      []userRow
	Days     int
}

type userRow struct {
	Email         string
	Plan          string
	Requests      int
	Tokens        int64
	CostUSD       float64
	ShareOfCost   float64
	LastRequestAt string
	JoinedAt      string
}

func (s *Server) handleDashboard(w http.ResponseWriter, r *http.Request) {
	overview, err := s.store.Overview(r.Context())
	if err != nil {
		s.fail(w, r, "Could not read the usage figures", err)
		return
	}
	series, err := s.store.DailyUsageSeries(r.Context(), chartDays)
	if err != nil {
		s.fail(w, r, "Could not read the daily series", err)
		return
	}
	rows, err := s.store.UserUsageRows(r.Context(), topUsers, 0)
	if err != nil {
		s.fail(w, r, "Could not read the per-user breakdown", err)
		return
	}

	s.render(w, "dashboard", dashboardPage{
		pageData: pageData{Title: "Overview", Admin: currentAdmin(r), CSRFToken: s.csrfToken(w, r)},
		Overview: overview,
		Chart:    buildChart(series),
		Top:      toRows(rows, overview.TotalCostUSD),
		Days:     chartDays,
	})
}

// ----------------------------------------------------------------- users ----

type usersPage struct {
	pageData
	Users    []userRow
	Page     int
	NextPage int
	PrevPage int
	HasNext  bool
}

func (s *Server) handleUsers(w http.ResponseWriter, r *http.Request) {
	page, _ := strconv.Atoi(r.URL.Query().Get("page"))
	if page < 1 {
		page = 1
	}
	offset := (page - 1) * pageSize

	overview, err := s.store.Overview(r.Context())
	if err != nil {
		s.fail(w, r, "Could not read the usage figures", err)
		return
	}
	// One extra row tells us whether a next page exists without a second query.
	rows, err := s.store.UserUsageRows(r.Context(), pageSize+1, offset)
	if err != nil {
		s.fail(w, r, "Could not read the user list", err)
		return
	}
	hasNext := len(rows) > pageSize
	if hasNext {
		rows = rows[:pageSize]
	}

	s.render(w, "users", usersPage{
		pageData: pageData{Title: "Users", Admin: currentAdmin(r), CSRFToken: s.csrfToken(w, r)},
		Users:    toRows(rows, overview.TotalCostUSD),
		Page:     page,
		NextPage: page + 1,
		PrevPage: page - 1,
		HasNext:  hasNext,
	})
}

// -------------------------------------------------------------- settings ----

func (s *Server) handleSettingsForm(w http.ResponseWriter, r *http.Request) {
	s.render(w, "settings", pageData{
		Title:     "Admin account",
		Admin:     currentAdmin(r),
		CSRFToken: s.csrfToken(w, r),
	})
}

func (s *Server) handleSettingsSave(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad request", http.StatusBadRequest)
		return
	}
	admin := currentAdmin(r)
	data := pageData{Title: "Admin account", Admin: admin, CSRFToken: s.csrfToken(w, r)}

	if !s.checkCSRF(r) {
		data.Error = "Your session expired. Try again."
		s.render(w, "settings", data)
		return
	}

	currentPassword := r.FormValue("current_password")
	if !auth.CheckPassword(admin.PasswordHash, currentPassword) {
		// Changing credentials always requires the current password, so a stolen
		// session alone cannot lock the operator out.
		data.Error = "The current password is wrong."
		s.render(w, "settings", data)
		return
	}

	username := strings.ToLower(strings.TrimSpace(r.FormValue("username")))
	if username == "" {
		data.Error = "The username cannot be empty."
		s.render(w, "settings", data)
		return
	}

	newPassword := r.FormValue("new_password")
	confirmPassword := r.FormValue("confirm_password")
	hash := admin.PasswordHash

	if newPassword != "" {
		if newPassword != confirmPassword {
			data.Error = "The two new passwords do not match."
			s.render(w, "settings", data)
			return
		}
		if err := auth.ValidatePassword(newPassword); err != nil {
			data.Error = err.Error()
			s.render(w, "settings", data)
			return
		}
		hashed, err := auth.HashPassword(newPassword)
		if err != nil {
			data.Error = "Could not store the new password."
			s.render(w, "settings", data)
			return
		}
		hash = hashed
	}

	if err := s.store.UpdateAdminCredentials(r.Context(), admin.ID, username, hash); err != nil {
		if errors.Is(err, store.ErrEmailTaken) {
			data.Error = "That username is already taken."
		} else {
			s.logger.Error("could not update admin credentials", slog.String("error", err.Error()))
			data.Error = "Could not save the change."
		}
		s.render(w, "settings", data)
		return
	}

	// The update moved password_changed_at, which invalidated this session too —
	// issue a fresh one so the operator is not thrown out by their own edit.
	updated, err := s.store.AdminByID(r.Context(), admin.ID)
	if err != nil {
		s.clearSession(w)
		http.Redirect(w, r, "/admin/login", http.StatusSeeOther)
		return
	}
	s.issueSession(w, updated.ID, updated.PasswordChangedAt)

	data.Admin = updated
	data.Notice = "Saved. Every other session has been signed out."
	s.render(w, "settings", data)
}

// ------------------------------------------------------------------ util ----

func (s *Server) fail(w http.ResponseWriter, r *http.Request, message string, err error) {
	s.logger.Error(message, slog.String("error", err.Error()))
	w.WriteHeader(http.StatusInternalServerError)
	s.render(w, "error", pageData{Title: "Error", Admin: currentAdmin(r), Error: message})
}

func toRows(rows []store.UserUsage, totalCost float64) []userRow {
	out := make([]userRow, 0, len(rows))
	for _, row := range rows {
		share := 0.0
		if totalCost > 0 {
			share = row.CostUSD / totalCost * 100
		}
		out = append(out, userRow{
			Email:         row.Email,
			Plan:          row.Plan,
			Requests:      row.Requests,
			Tokens:        row.InputTokens + row.OutputTokens,
			CostUSD:       row.CostUSD,
			ShareOfCost:   share,
			LastRequestAt: humanTime(row.LastRequestAt),
			JoinedAt:      row.CreatedAt.UTC().Format("2006-01-02"),
		})
	}
	return out
}

const (
	chartDays = 14
	topUsers  = 8
	pageSize  = 50
)

var _ = time.Now
