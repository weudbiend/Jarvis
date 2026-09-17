package adminui

import (
	"context"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"os"
	"testing"
	"time"

	"github.com/weudbiend/jarvis/backend/internal/store"
)

// richStore backs the preview with data that looks like a month of real use.
type richStore struct{ fakeStore }

func (r *richStore) Overview(context.Context) (store.Overview, error) {
	return store.Overview{
		TotalUsers: 142, NewUsers7d: 23, ActiveUsers7d: 87,
		TotalRequests: 18_432, InputTokens: 7_412_900, OutputTokens: 1_284_300,
		TotalCostUSD: 31.47, CostTodayUSD: 1.82, Cost30dUSD: 28.90,
	}, nil
}

func (r *richStore) UserUsageRows(context.Context, int, int) ([]store.UserUsage, error) {
	now := time.Now()
	sample := []struct {
		email string
		req   int
		in    int64
		out   int64
		cost  float64
	}{
		{"aziz.karimov@example.com", 3120, 1_240_000, 210_000, 6.82},
		{"dilnoza@example.com", 2480, 980_000, 178_000, 5.31},
		{"sardor.t@example.com", 1890, 742_000, 131_000, 4.02},
		{"malika@example.com", 1204, 486_000, 88_000, 2.61},
		{"jahongir@example.com", 870, 351_000, 62_000, 1.88},
		{"nodira.s@example.com", 640, 259_000, 44_000, 1.39},
		{"bekzod@example.com", 318, 128_000, 22_000, 0.69},
		{"newcomer@example.com", 0, 0, 0, 0},
	}
	rows := make([]store.UserUsage, 0, len(sample))
	for index, entry := range sample {
		last := now.Add(-time.Duration(index*7) * time.Hour)
		var lastSeen *time.Time
		if entry.req > 0 {
			lastSeen = &last
		}
		rows = append(rows, store.UserUsage{
			ID: entry.email, Email: entry.email, Plan: "beta",
			CreatedAt:     now.AddDate(0, 0, -30+index*3),
			Requests:      entry.req,
			InputTokens:   entry.in,
			OutputTokens:  entry.out,
			CostUSD:       entry.cost,
			LastRequestAt: lastSeen,
		})
	}
	return rows, nil
}

func (r *richStore) DailyUsageSeries(_ context.Context, days int) ([]store.DailyUsage, error) {
	shape := []float64{0.4, 0.9, 1.3, 0.8, 1.6, 2.1, 1.1, 0.6, 1.9, 2.8, 2.2, 1.4, 2.6, 1.82}
	today := time.Now().UTC().Truncate(24 * time.Hour)
	series := make([]store.DailyUsage, 0, days)
	for index := 0; index < days && index < len(shape); index++ {
		cost := shape[index]
		series = append(series, store.DailyUsage{
			Day:      today.AddDate(0, 0, -(days - 1 - index)),
			Requests: int(cost * 420),
			Tokens:   int64(cost * 180_000),
			CostUSD:  cost,
		})
	}
	return series, nil
}

// TestRenderPreview writes the panel to disk so a human can look at it before it
// is ever deployed. Skipped unless ADMINUI_PREVIEW_DIR is set.
func TestRenderPreview(t *testing.T) {
	outputDir := os.Getenv("ADMINUI_PREVIEW_DIR")
	if outputDir == "" {
		t.Skip("set ADMINUI_PREVIEW_DIR to render the preview")
	}

	base := newFakeStore(t, "operator", "hunter2000")
	fake := &richStore{fakeStore: *base}
	server := testServer(t, &fake.fakeStore)
	server.store = fake

	cookies := signIn(t, server, "operator", "hunter2000")

	for path, name := range map[string]string{
		"/admin":          "dashboard.html",
		"/admin/users":    "users.html",
		"/admin/settings": "settings.html",
	} {
		request := httptest.NewRequest(http.MethodGet, path, nil)
		for _, cookie := range cookies {
			request.AddCookie(cookie)
		}
		response := httptest.NewRecorder()
		server.Handler().ServeHTTP(response, request)
		if response.Code != http.StatusOK {
			t.Fatalf("%s: want 200, got %d", path, response.Code)
		}
		if err := os.WriteFile(outputDir+"/"+name, response.Body.Bytes(), 0o644); err != nil {
			t.Fatalf("write %s: %v", name, err)
		}
	}

	// The login page too, without a session.
	login := httptest.NewRecorder()
	server.Handler().ServeHTTP(login, httptest.NewRequest(http.MethodGet, "/admin/login", nil))
	if err := os.WriteFile(outputDir+"/login.html", login.Body.Bytes(), 0o644); err != nil {
		t.Fatalf("write login: %v", err)
	}

	_ = io.Discard
	_ = slog.LevelInfo
}
