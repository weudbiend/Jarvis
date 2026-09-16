# JARVIS backend. `make help` lists the targets.
.PHONY: help build run test vet fmt lint docker up down

BINARY := bin/jarvis-server

help:
	@grep -E '^[a-z-]+:.*' Makefile | grep -v grep | cut -d: -f1 | sort

build:
	go build -trimpath -o $(BINARY) ./cmd/jarvis-server

run:
	go run ./cmd/jarvis-server

test:
	go test ./... -race -count=1

vet:
	go vet ./...

fmt:
	gofmt -l -w .

lint: vet
	@gofmt -l . | grep . && { echo "gofmt needed (run make fmt)"; exit 1; } || echo "formatting ok"

docker:
	docker build -t jarvis-backend .

up:
	docker compose up --build

down:
	docker compose down -v
