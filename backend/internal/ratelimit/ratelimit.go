// Package ratelimit protects the backend and the AI budget (README §30, §33).
package ratelimit

import (
	"context"
	"sync"
	"time"

	"github.com/redis/go-redis/v9"
)

type Limiter interface {
	// Allow reports whether the key may perform another request in this window.
	Allow(ctx context.Context, key string) (bool, error)
	Close() error
}

// NewLimiter returns a Redis-backed limiter when Redis is configured, and an
// in-process one otherwise. Redis matters as soon as there is more than one
// server instance (README §31).
func NewLimiter(redisURL string, perMinute int) (Limiter, error) {
	if redisURL == "" {
		return NewMemoryLimiter(perMinute), nil
	}
	options, err := redis.ParseURL(redisURL)
	if err != nil {
		return nil, err
	}
	return &redisLimiter{client: redis.NewClient(options), perMinute: perMinute}, nil
}

type redisLimiter struct {
	client    *redis.Client
	perMinute int
}

func (r *redisLimiter) Allow(ctx context.Context, key string) (bool, error) {
	window := time.Now().UTC().Format("2006-01-02T15:04")
	redisKey := "ratelimit:" + key + ":" + window

	count, err := r.client.Incr(ctx, redisKey).Result()
	if err != nil {
		// A limiter outage must not take the assistant down with it.
		return true, err
	}
	if count == 1 {
		r.client.Expire(ctx, redisKey, 2*time.Minute)
	}
	return count <= int64(r.perMinute), nil
}

func (r *redisLimiter) Close() error { return r.client.Close() }

type MemoryLimiter struct {
	perMinute int
	mu        sync.Mutex
	windows   map[string]windowCount
}

type windowCount struct {
	window string
	count  int
}

func NewMemoryLimiter(perMinute int) *MemoryLimiter {
	return &MemoryLimiter{perMinute: perMinute, windows: make(map[string]windowCount)}
}

func (m *MemoryLimiter) Allow(_ context.Context, key string) (bool, error) {
	window := time.Now().UTC().Format("2006-01-02T15:04")

	m.mu.Lock()
	defer m.mu.Unlock()

	entry, ok := m.windows[key]
	if !ok || entry.window != window {
		entry = windowCount{window: window, count: 0}
		// Old windows are dropped lazily; this map only ever holds live keys.
		m.prune(window)
	}
	entry.count++
	m.windows[key] = entry
	return entry.count <= m.perMinute, nil
}

func (m *MemoryLimiter) prune(current string) {
	for key, entry := range m.windows {
		if entry.window != current {
			delete(m.windows, key)
		}
	}
}

func (m *MemoryLimiter) Close() error { return nil }
