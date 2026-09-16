package ratelimit

import (
	"context"
	"testing"
)

func TestMemoryLimiterBlocksAfterTheBudget(t *testing.T) {
	limiter := NewMemoryLimiter(3)
	ctx := context.Background()

	for i := 0; i < 3; i++ {
		allowed, err := limiter.Allow(ctx, "user-1")
		if err != nil || !allowed {
			t.Fatalf("request %d should be allowed (err=%v)", i+1, err)
		}
	}
	allowed, _ := limiter.Allow(ctx, "user-1")
	if allowed {
		t.Fatal("the fourth request should be blocked")
	}
}

func TestMemoryLimiterIsPerKey(t *testing.T) {
	limiter := NewMemoryLimiter(1)
	ctx := context.Background()

	if allowed, _ := limiter.Allow(ctx, "user-1"); !allowed {
		t.Fatal("first user should be allowed")
	}
	if allowed, _ := limiter.Allow(ctx, "user-2"); !allowed {
		t.Fatal("a different user must have their own budget")
	}
}
