package store

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"
)

// Memory is a user-approved long-term memory entry (README §26).
type Memory struct {
	ID        string
	UserID    string
	Kind      string
	Content   string
	CreatedAt time.Time
	UpdatedAt time.Time
}

func (s *Store) CreateMemory(ctx context.Context, userID, kind, content string) (Memory, error) {
	var entry Memory
	err := s.pool.QueryRow(ctx, `
		INSERT INTO memories (user_id, kind, content)
		VALUES ($1, $2, $3)
		RETURNING id, user_id, kind, content, created_at, updated_at`,
		userID, kind, content,
	).Scan(&entry.ID, &entry.UserID, &entry.Kind, &entry.Content, &entry.CreatedAt, &entry.UpdatedAt)
	return entry, err
}

func (s *Store) Memories(ctx context.Context, userID string) ([]Memory, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT id, user_id, kind, content, created_at, updated_at
		FROM memories WHERE user_id = $1 ORDER BY updated_at DESC LIMIT 200`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	entries := make([]Memory, 0, 16)
	for rows.Next() {
		var entry Memory
		if err := rows.Scan(&entry.ID, &entry.UserID, &entry.Kind, &entry.Content,
			&entry.CreatedAt, &entry.UpdatedAt); err != nil {
			return nil, err
		}
		entries = append(entries, entry)
	}
	return entries, rows.Err()
}

// DeleteMemory scopes the delete to the owner, so one user can never remove
// another's data.
func (s *Store) DeleteMemory(ctx context.Context, userID, id string) error {
	tag, err := s.pool.Exec(ctx, `DELETE FROM memories WHERE id = $1 AND user_id = $2`, id, userID)
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}
