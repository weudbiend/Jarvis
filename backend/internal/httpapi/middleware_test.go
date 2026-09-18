package httpapi

import (
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"
)

// The streaming assistant endpoint asks its writer whether it can flush. Every
// request passes through withLogging first, so the answer has to be about the
// connection rather than about the wrapper — when it was not, every turn came
// back as a 500 and nothing was written to the log.
func TestLoggingWrapperStaysFlushable(t *testing.T) {
	server := &Server{logger: slog.New(slog.NewTextHandler(io.Discard, nil))}

	var flusher, unwrapped bool
	handler := server.withLogging(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, flusher = w.(http.Flusher)
		_, unwrapped = w.(interface{ Unwrap() http.ResponseWriter })
		w.WriteHeader(http.StatusOK)
		if err := http.NewResponseController(w).Flush(); err != nil {
			t.Errorf("the response controller could not flush: %v", err)
		}
	}))

	recorder := httptest.NewRecorder()
	handler.ServeHTTP(recorder, httptest.NewRequest(http.MethodPost, "/api/v1/assistant/message/stream", nil))

	if !flusher {
		t.Error("the handler's writer is not an http.Flusher, so nothing can be streamed through it")
	}
	if !unwrapped {
		t.Error("the writer cannot be unwrapped, so http.ResponseController cannot reach the connection")
	}
	if recorder.Code != http.StatusOK {
		t.Errorf("status = %d", recorder.Code)
	}
	if !recorder.Flushed {
		t.Error("the flush never reached the underlying writer")
	}
}
