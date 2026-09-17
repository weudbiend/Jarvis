# Build
#
# This tag must match the `go` directive in go.mod. The official images set
# GOTOOLCHAIN=local, so an older builder fails here even when a local `go build`
# succeeds by quietly downloading a newer toolchain. CI checks the two agree.
FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/jarvis-server ./cmd/jarvis-server

# Run
FROM gcr.io/distroless/static-debian12:nonroot
WORKDIR /app
COPY --from=build /out/jarvis-server /app/jarvis-server
USER nonroot:nonroot
EXPOSE 8080
ENTRYPOINT ["/app/jarvis-server"]
