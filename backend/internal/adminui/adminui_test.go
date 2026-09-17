package adminui

import (
	"context"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/auth"
	"github.com/weudbiend/jarvis/backend/internal/store"
)

// ------------------------------------------------------------- fake store ---

type fakeStore struct {
	admin    store.Admin
	adminSet bool
	updates  int
}

func newFakeStore(t *testing.T, username, password string) *fakeStore {
	t.Helper()
	hash, err := auth.HashPassword(password)
	if err != nil {
		t.Fatalf("hash: %v", err)
	}
	return &fakeStore{
		adminSet: true,
		admin: store.Admin{
			ID:                "admin-1",
			Username:          username,
			PasswordHash:      hash,
			CreatedAt:         time.Now(),
			PasswordChangedAt: time.Unix(1700000000, 0),
		},
	}
}

func (f *fakeStore) AdminCount(context.Context) (int, error) {
	if f.adminSet {
		return 1, nil
	}
	return 0, nil
}

func (f *fakeStore) CreateAdmin(_ context.Context, username, hash string) (store.Admin, error) {
	f.admin = store.Admin{ID: "admin-1", Username: username, PasswordHash: hash,
		PasswordChangedAt: time.Unix(1700000000, 0)}
	f.adminSet = true
	return f.admin, nil
}

func (f *fakeStore) AdminByUsername(_ context.Context, username string) (store.Admin, error) {
	if !f.adminSet || f.admin.Username != username {
		return store.Admin{}, store.ErrNotFound
	}
	return f.admin, nil
}

func (f *fakeStore) AdminByID(_ context.Context, id string) (store.Admin, error) {
	if !f.adminSet || f.admin.ID != id {
		return store.Admin{}, store.ErrNotFound
	}
	return f.admin, nil
}

func (f *fakeStore) TouchAdminLogin(context.Context, string) error { return nil }

func (f *fakeStore) UpdateAdminCredentials(_ context.Context, _, username, hash string) error {
	f.admin.Username = username
	f.admin.PasswordHash = hash
	f.admin.PasswordChangedAt = time.Now()
	f.updates++
	return nil
}

func (f *fakeStore) Overview(context.Context) (store.Overview, error) {
	return store.Overview{TotalUsers: 3, ActiveUsers7d: 2, TotalRequests: 120,
		InputTokens: 50_000, OutputTokens: 12_000, TotalCostUSD: 1.2345}, nil
}

func (f *fakeStore) UserUsageRows(context.Context, int, int) ([]store.UserUsage, error) {
	return []store.UserUsage{{
		ID: "u1", Email: "aziz@example.com", Plan: "beta",
		CreatedAt: time.Now(), Requests: 100, InputTokens: 40_000,
		OutputTokens: 10_000, CostUSD: 1.0,
	}}, nil
}

func (f *fakeStore) DailyUsageSeries(context.Context, int) ([]store.DailyUsage, error) {
	day := time.Now().UTC().Truncate(24 * time.Hour)
	return []store.DailyUsage{
		{Day: day.AddDate(0, 0, -1), Requests: 20, Tokens: 5_000, CostUSD: 0.2},
		{Day: day, Requests: 40, Tokens: 9_000, CostUSD: 0.5},
	}, nil
}

func testServer(t *testing.T, fake *fakeStore) *Server {
	t.Helper()
	server, err := New(fake, nil, []byte("0123456789abcdef0123456789abcdef"), false,
		slog.New(slog.NewTextHandler(io.Discard, nil)))
	if err != nil {
		t.Fatalf("new: %v", err)
	}
	return server
}

// signIn performs a real login and returns the cookies it produced.
func signIn(t *testing.T, server *Server, username, password string) []*http.Cookie {
	t.Helper()
	handler := server.Handler()

	formPage := httptest.NewRecorder()
	handler.ServeHTTP(formPage, httptest.NewRequest(http.MethodGet, "/admin/login", nil))
	cookies := formPage.Result().Cookies()

	csrf := ""
	for _, cookie := range cookies {
		if cookie.Name == csrfCookie {
			csrf = cookie.Value
		}
	}

	body := strings.NewReader("username=" + username + "&password=" + password + "&csrf_token=" + csrf)
	request := httptest.NewRequest(http.MethodPost, "/admin/login", body)
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	for _, cookie := range cookies {
		request.AddCookie(cookie)
	}

	response := httptest.NewRecorder()
	handler.ServeHTTP(response, request)
	if response.Code != http.StatusSeeOther {
		t.Fatalf("login: want 303, got %d", response.Code)
	}
	return append(cookies, response.Result().Cookies()...)
}

// ------------------------------------------------------------------ tests ---

func TestDashboardRequiresAuthentication(t *testing.T) {
	server := testServer(t, newFakeStore(t, "operator", "hunter2000"))

	response := httptest.NewRecorder()
	server.Handler().ServeHTTP(response, httptest.NewRequest(http.MethodGet, "/admin", nil))

	if response.Code != http.StatusSeeOther {
		t.Fatalf("want a redirect to the login page, got %d", response.Code)
	}
	if location := response.Header().Get("Location"); location != "/admin/login" {
		t.Fatalf("want /admin/login, got %q", location)
	}
}

func TestSignInThenSeeTheNumbers(t *testing.T) {
	fake := newFakeStore(t, "operator", "hunter2000")
	server := testServer(t, fake)
	cookies := signIn(t, server, "operator", "hunter2000")

	request := httptest.NewRequest(http.MethodGet, "/admin", nil)
	for _, cookie := range cookies {
		request.AddCookie(cookie)
	}
	response := httptest.NewRecorder()
	server.Handler().ServeHTTP(response, request)

	if response.Code != http.StatusOK {
		t.Fatalf("want 200, got %d", response.Code)
	}
	body := response.Body.String()
	for _, expected := range []string{"aziz@example.com", "$1.23", "Users"} {
		if !strings.Contains(body, expected) {
			t.Errorf("dashboard is missing %q", expected)
		}
	}
}

func TestWrongPasswordIsRefused(t *testing.T) {
	server := testServer(t, newFakeStore(t, "operator", "hunter2000"))
	handler := server.Handler()

	formPage := httptest.NewRecorder()
	handler.ServeHTTP(formPage, httptest.NewRequest(http.MethodGet, "/admin/login", nil))
	cookies := formPage.Result().Cookies()
	csrf := cookies[0].Value

	body := strings.NewReader("username=operator&password=wrongpassword1&csrf_token=" + csrf)
	request := httptest.NewRequest(http.MethodPost, "/admin/login", body)
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	for _, cookie := range cookies {
		request.AddCookie(cookie)
	}
	response := httptest.NewRecorder()
	handler.ServeHTTP(response, request)

	if response.Code != http.StatusUnauthorized {
		t.Fatalf("want 401, got %d", response.Code)
	}
	for _, cookie := range response.Result().Cookies() {
		if cookie.Name == sessionCookie && cookie.Value != "" {
			t.Fatal("a failed login must not issue a session")
		}
	}
}

func TestLoginWithoutCSRFTokenIsRefused(t *testing.T) {
	server := testServer(t, newFakeStore(t, "operator", "hunter2000"))

	body := strings.NewReader("username=operator&password=hunter2000")
	request := httptest.NewRequest(http.MethodPost, "/admin/login", body)
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	response := httptest.NewRecorder()
	server.Handler().ServeHTTP(response, request)

	if response.Code == http.StatusSeeOther {
		t.Fatal("a cross-site form post must not sign in")
	}
}

func TestChangingCredentialsNeedsTheCurrentPassword(t *testing.T) {
	fake := newFakeStore(t, "operator", "hunter2000")
	server := testServer(t, fake)
	cookies := signIn(t, server, "operator", "hunter2000")

	csrf := ""
	for _, cookie := range cookies {
		if cookie.Name == csrfCookie {
			csrf = cookie.Value
		}
	}
	body := strings.NewReader(
		"username=operator&new_password=newpassword9&confirm_password=newpassword9" +
			"&current_password=notitreally&csrf_token=" + csrf)
	request := httptest.NewRequest(http.MethodPost, "/admin/settings", body)
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	for _, cookie := range cookies {
		request.AddCookie(cookie)
	}
	response := httptest.NewRecorder()
	server.Handler().ServeHTTP(response, request)

	if fake.updates != 0 {
		t.Fatal("credentials changed without the current password")
	}
	if !strings.Contains(response.Body.String(), "current password is wrong") {
		t.Fatalf("the operator should be told why it failed, got: %s", response.Body.String())
	}
}

func TestChangingCredentialsWorksAndInvalidatesOtherSessions(t *testing.T) {
	fake := newFakeStore(t, "operator", "hunter2000")
	server := testServer(t, fake)
	cookies := signIn(t, server, "operator", "hunter2000")

	// A session captured before the change, standing in for another browser.
	staleSession := ""
	csrf := ""
	for _, cookie := range cookies {
		switch cookie.Name {
		case sessionCookie:
			staleSession = cookie.Value
		case csrfCookie:
			csrf = cookie.Value
		}
	}

	body := strings.NewReader(
		"username=chief&new_password=newpassword9&confirm_password=newpassword9" +
			"&current_password=hunter2000&csrf_token=" + csrf)
	request := httptest.NewRequest(http.MethodPost, "/admin/settings", body)
	request.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	for _, cookie := range cookies {
		request.AddCookie(cookie)
	}
	response := httptest.NewRecorder()
	server.Handler().ServeHTTP(response, request)

	if fake.updates != 1 {
		t.Fatalf("want one update, got %d", fake.updates)
	}
	if fake.admin.Username != "chief" {
		t.Fatalf("username not changed: %q", fake.admin.Username)
	}
	if !auth.CheckPassword(fake.admin.PasswordHash, "newpassword9") {
		t.Fatal("the new password does not verify")
	}

	// The old cookie must no longer open the dashboard.
	stale := httptest.NewRequest(http.MethodGet, "/admin", nil)
	stale.AddCookie(&http.Cookie{Name: sessionCookie, Value: staleSession})
	staleResponse := httptest.NewRecorder()
	server.Handler().ServeHTTP(staleResponse, stale)

	if staleResponse.Code != http.StatusSeeOther {
		t.Fatalf("a session from before the password change must be rejected, got %d", staleResponse.Code)
	}
}

func TestTamperedSessionCookieIsRejected(t *testing.T) {
	fake := newFakeStore(t, "operator", "hunter2000")
	server := testServer(t, fake)

	forged := encodeSession([]byte("some other secret"), session{
		adminID:           "admin-1",
		passwordChangedAt: fake.admin.PasswordChangedAt.Unix(),
		expiresAt:         time.Now().Add(time.Hour).Unix(),
	})
	request := httptest.NewRequest(http.MethodGet, "/admin", nil)
	request.AddCookie(&http.Cookie{Name: sessionCookie, Value: forged})
	response := httptest.NewRecorder()
	server.Handler().ServeHTTP(response, request)

	if response.Code != http.StatusSeeOther {
		t.Fatalf("a cookie signed with another key must not authenticate, got %d", response.Code)
	}
}

func TestExpiredSessionIsRejected(t *testing.T) {
	secret := []byte("0123456789abcdef0123456789abcdef")
	derived := auth.Derive(secret, "jarvis-admin-panel")
	expired := encodeSession(derived, session{
		adminID:   "admin-1",
		expiresAt: time.Now().Add(-time.Minute).Unix(),
	})
	if _, err := decodeSession(derived, expired); err == nil {
		t.Fatal("an expired session must not decode")
	}
}

func TestBootstrapCreatesTheFirstAdminOnlyOnce(t *testing.T) {
	fake := &fakeStore{}
	logger := slog.New(slog.NewTextHandler(io.Discard, nil))

	if err := EnsureAdmin(context.Background(), fake, "Operator", "bootstrap123", logger); err != nil {
		t.Fatalf("ensure: %v", err)
	}
	if fake.admin.Username != "operator" {
		t.Fatalf("username should be normalised, got %q", fake.admin.Username)
	}
	if !auth.CheckPassword(fake.admin.PasswordHash, "bootstrap123") {
		t.Fatal("the bootstrap password does not verify")
	}

	// A second call must not overwrite credentials the operator has since changed.
	before := fake.admin.PasswordHash
	if err := EnsureAdmin(context.Background(), fake, "someone", "different123", logger); err != nil {
		t.Fatalf("ensure again: %v", err)
	}
	if fake.admin.PasswordHash != before {
		t.Fatal("an existing admin must not be replaced on boot")
	}
}

func TestChartHandlesAnEmptySeries(t *testing.T) {
	result := buildChart(nil)
	if !result.Empty || len(result.Bars) != 0 {
		t.Fatal("an empty series must render as an empty frame, not a divide by zero")
	}
}

func TestChartLabelsOnlyThePeak(t *testing.T) {
	day := time.Now().UTC().Truncate(24 * time.Hour)
	result := buildChart([]store.DailyUsage{
		{Day: day.AddDate(0, 0, -2), CostUSD: 0.1},
		{Day: day.AddDate(0, 0, -1), CostUSD: 0.9},
		{Day: day, CostUSD: 0.4},
	})

	labelled := 0
	for _, entry := range result.Bars {
		if entry.Label != "" {
			labelled++
		}
		if entry.Height <= 0 {
			t.Error("every bar needs a visible height")
		}
	}
	if labelled != 1 {
		t.Fatalf("only the peak gets a value label, got %d", labelled)
	}
	if result.MaxLabel != "$0.900" {
		t.Fatalf("unexpected peak label: %s", result.MaxLabel)
	}
}
