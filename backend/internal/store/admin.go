package store

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"
)

// Admin is an operator of the panel, not a JARVIS user.
type Admin struct {
	ID                string
	Username          string
	PasswordHash      string
	CreatedAt         time.Time
	PasswordChangedAt time.Time
	LastLoginAt       *time.Time
}

func (s *Store) AdminCount(ctx context.Context) (int, error) {
	var count int
	err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM admins`).Scan(&count)
	return count, err
}

func (s *Store) CreateAdmin(ctx context.Context, username, passwordHash string) (Admin, error) {
	var admin Admin
	err := s.pool.QueryRow(ctx, `
		INSERT INTO admins (username, password_hash)
		VALUES (lower($1), $2)
		RETURNING id, username, password_hash, created_at, password_changed_at, last_login_at`,
		username, passwordHash,
	).Scan(&admin.ID, &admin.Username, &admin.PasswordHash,
		&admin.CreatedAt, &admin.PasswordChangedAt, &admin.LastLoginAt)
	if err != nil && isUniqueViolation(err) {
		return Admin{}, ErrEmailTaken
	}
	return admin, err
}

func (s *Store) AdminByUsername(ctx context.Context, username string) (Admin, error) {
	var admin Admin
	err := s.pool.QueryRow(ctx, `
		SELECT id, username, password_hash, created_at, password_changed_at, last_login_at
		FROM admins WHERE username = lower($1)`, username,
	).Scan(&admin.ID, &admin.Username, &admin.PasswordHash,
		&admin.CreatedAt, &admin.PasswordChangedAt, &admin.LastLoginAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return Admin{}, ErrNotFound
	}
	return admin, err
}

func (s *Store) AdminByID(ctx context.Context, id string) (Admin, error) {
	var admin Admin
	err := s.pool.QueryRow(ctx, `
		SELECT id, username, password_hash, created_at, password_changed_at, last_login_at
		FROM admins WHERE id = $1`, id,
	).Scan(&admin.ID, &admin.Username, &admin.PasswordHash,
		&admin.CreatedAt, &admin.PasswordChangedAt, &admin.LastLoginAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return Admin{}, ErrNotFound
	}
	return admin, err
}

func (s *Store) TouchAdminLogin(ctx context.Context, id string) error {
	_, err := s.pool.Exec(ctx, `UPDATE admins SET last_login_at = now() WHERE id = $1`, id)
	return err
}

// UpdateAdminCredentials changes the username, the password, or both.
//
// password_changed_at moves either way, which is what logs out every other
// session after the operator edits their own credentials.
func (s *Store) UpdateAdminCredentials(ctx context.Context, id, username, passwordHash string) error {
	tag, err := s.pool.Exec(ctx, `
		UPDATE admins
		SET username = lower($2),
		    password_hash = $3,
		    password_changed_at = now()
		WHERE id = $1`, id, username, passwordHash)
	if err != nil {
		if isUniqueViolation(err) {
			return ErrEmailTaken
		}
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}
