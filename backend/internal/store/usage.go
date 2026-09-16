package store

import (
	"context"
	"time"
)

// UsageRecord is written server-side after every model call. The client never
// reports its own usage (README §33 — clients must not be able to manipulate it).
type UsageRecord struct {
	UserID       string
	Model        string
	InputTokens  int
	OutputTokens int
	CostUSD      float64
	CreatedAt    time.Time
}

type UsageSummary struct {
	PeriodStart  time.Time
	PeriodEnd    time.Time
	RequestCount int
	InputTokens  int
	OutputTokens int
	CostUSD      float64
}

func (s *Store) RecordUsage(ctx context.Context, record UsageRecord) error {
	_, err := s.pool.Exec(ctx, `
		INSERT INTO usage_records (user_id, model, input_tokens, output_tokens, cost_usd)
		VALUES ($1, $2, $3, $4, $5)`,
		record.UserID, record.Model, record.InputTokens, record.OutputTokens, record.CostUSD)
	return err
}

func (s *Store) UsageSince(ctx context.Context, userID string, since time.Time) (UsageSummary, error) {
	summary := UsageSummary{PeriodStart: since, PeriodEnd: time.Now()}
	err := s.pool.QueryRow(ctx, `
		SELECT
			COUNT(*),
			COALESCE(SUM(input_tokens), 0),
			COALESCE(SUM(output_tokens), 0),
			COALESCE(SUM(cost_usd), 0)
		FROM usage_records
		WHERE user_id = $1 AND created_at >= $2`, userID, since,
	).Scan(&summary.RequestCount, &summary.InputTokens, &summary.OutputTokens, &summary.CostUSD)
	return summary, err
}

// RequestsToday backs the daily quota check.
func (s *Store) RequestsToday(ctx context.Context, userID string) (int, error) {
	var count int
	startOfDay := time.Now().UTC().Truncate(24 * time.Hour)
	err := s.pool.QueryRow(ctx, `
		SELECT COUNT(*) FROM usage_records WHERE user_id = $1 AND created_at >= $2`,
		userID, startOfDay).Scan(&count)
	return count, err
}
