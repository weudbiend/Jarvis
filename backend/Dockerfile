# Build
FROM golang:1.23-alpine AS build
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
