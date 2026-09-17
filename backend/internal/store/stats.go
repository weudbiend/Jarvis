package store

import (
	"context"
	"time"
)

// Overview is what the panel shows above the fold: how many people use JARVIS
// and what it costs in total (master instruction §35).
type Overview struct {
	TotalUsers    int
	NewUsers7d    int
	ActiveUsers7d int
	TotalRequests int
	InputTokens   int64
	OutputTokens  int64
	TotalCostUSD  float64
	CostTodayUSD  float64
	Cost30dUSD    float64
}

// UserUsage is one row of the per-user breakdown.
type UserUsage struct {
	ID            string
	Email         string
	Plan          string
	CreatedAt     time.Time
	Requests      int
	InputTokens   int64
	OutputTokens  int64
	CostUSD       float64
	LastRequestAt *time.Time
}

// DailyUsage is one bar of the spend chart.
type DailyUsage struct {
	Day      time.Time
	Requests int
	Tokens   int64
	CostUSD  float64
}

func (s *Store) Overview(ctx context.Context) (Overview, error) {
	var overview Overview

	err := s.pool.QueryRow(ctx, `
		SELECT
			(SELECT COUNT(*) FROM users),
			(SELECT COUNT(*) FROM users WHERE created_at >= now() - INTERVAL '7 days'),
			(SELECT COUNT(DISTINCT user_id) FROM usage_records WHERE created_at >= now() - INTERVAL '7 days')`,
	).Scan(&overview.TotalUsers, &overview.NewUsers7d, &overview.ActiveUsers7d)
	if err != nil {
		return Overview{}, err
	}

	err = s.pool.QueryRow(ctx, `
		SELECT
			COUNT(*),
			COALESCE(SUM(input_tokens), 0),
			COALESCE(SUM(output_tokens), 0),
			COALESCE(SUM(cost_usd), 0),
			COALESCE(SUM(cost_usd) FILTER (WHERE created_at >= date_trunc('day', now())), 0),
			COALESCE(SUM(cost_usd) FILTER (WHERE created_at >= now() - INTERVAL '30 days'), 0)
		FROM usage_records`,
	).Scan(&overview.TotalRequests, &overview.InputTokens, &overview.OutputTokens,
		&overview.TotalCostUSD, &overview.CostTodayUSD, &overview.Cost30dUSD)
	if err != nil {
		return Overview{}, err
	}
	return overview, nil
}

// UserUsageRows lists users with their consumption, costliest first.
//
// A LEFT JOIN so that someone who signed up and never spoke still appears —
// "how many people actually use it" is only answerable if the zeroes are visible.
func (s *Store) UserUsageRows(ctx context.Context, limit, offset int) ([]UserUsage, error) {
	if limit <= 0 || limit > 200 {
		limit = 50
	}
	rows, err := s.pool.Query(ctx, `
		SELECT
			u.id,
			u.email,
			u.plan,
			u.created_at,
			COUNT(r.id),
			COALESCE(SUM(r.input_tokens), 0),
			COALESCE(SUM(r.output_tokens), 0),
			COALESCE(SUM(r.cost_usd), 0),
			MAX(r.created_at)
		FROM users u
		LEFT JOIN usage_records r ON r.user_id = u.id
		GROUP BY u.id, u.email, u.plan, u.created_at
		ORDER BY COALESCE(SUM(r.cost_usd), 0) DESC, u.created_at DESC
		LIMIT $1 OFFSET $2`, limit, offset)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	usage := make([]UserUsage, 0, limit)
	for rows.Next() {
		var row UserUsage
		if err := rows.Scan(&row.ID, &row.Email, &row.Plan, &row.CreatedAt,
			&row.Requests, &row.InputTokens, &row.OutputTokens, &row.CostUSD,
			&row.LastRequestAt); err != nil {
			return nil, err
		}
		usage = append(usage, row)
	}
	return usage, rows.Err()
}

// DailyUsageSeries returns one entry per day for the last `days` days, including
// days with no activity, so the chart has no missing bars.
func (s *Store) DailyUsageSeries(ctx context.Context, days int) ([]DailyUsage, error) {
	if days <= 0 || days > 90 {
		days = 14
	}
	since := time.Now().UTC().AddDate(0, 0, -(days - 1)).Truncate(24 * time.Hour)

	rows, err := s.pool.Query(ctx, `
		SELECT
			date_trunc('day', created_at)::date AS day,
			COUNT(*),
			COALESCE(SUM(input_tokens + output_tokens), 0),
			COALESCE(SUM(cost_usd), 0)
		FROM usage_records
		WHERE created_at >= $1
		GROUP BY day
		ORDER BY day`, since)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	byDay := make(map[string]DailyUsage, days)
	for rows.Next() {
		var entry DailyUsage
		if err := rows.Scan(&entry.Day, &entry.Requests, &entry.Tokens, &entry.CostUSD); err != nil {
			return nil, err
		}
		byDay[entry.Day.Format(dayKey)] = entry
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}

	series := make([]DailyUsage, 0, days)
	for offset := 0; offset < days; offset++ {
		day := since.AddDate(0, 0, offset)
		if entry, ok := byDay[day.Format(dayKey)]; ok {
			entry.Day = day
			series = append(series, entry)
		} else {
			series = append(series, DailyUsage{Day: day})
		}
	}
	return series, nil
}

// UserCount is used by the bootstrap check and by tests.
func (s *Store) UserCount(ctx context.Context) (int, error) {
	var count int
	err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM users`).Scan(&count)
	return count, err
}

const dayKey = "2006-01-02"
