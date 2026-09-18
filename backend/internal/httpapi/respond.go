// Package httpapi exposes the versioned JARVIS API (README §31).
package httpapi

import (
	"encoding/json"
	"net/http"
)

type errorBody struct {
	Error string `json:"error"`
	Code  string `json:"code,omitempty"`
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	if payload == nil {
		return
	}
	if err := json.NewEncoder(w).Encode(payload); err != nil {
		// The status line is already out; nothing useful left to do but log.
		return
	}
}

func writeError(w http.ResponseWriter, status int, code, message string) {
	writeJSON(w, status, errorBody{Error: message, Code: code})
}

// decodeJSON reads a bounded request body: an assistant turn carries a screen
// summary and a screenshot can be a few megabytes, but nothing beyond that.
//
// Unknown fields are ignored, deliberately. The phone and the server update
// separately — the APK arrives when the user installs it, the server when the
// operator runs jarvis-update — so a newer app talking to an older server is
// not an edge case, it is every single upgrade until the two catch up. With
// strict decoding that combination returned 400 to every message the user sent,
// which looks exactly like a broken assistant and gives no hint that the server
// is simply behind. A field the server does not yet understand is one it should
// skip; catching our own typos is not worth bricking an install to do.
func decodeJSON(w http.ResponseWriter, r *http.Request, target any) bool {
	r.Body = http.MaxBytesReader(w, r.Body, maxRequestBytes)
	decoder := json.NewDecoder(r.Body)
	if err := decoder.Decode(target); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", "Malformed request body")
		return false
	}
	return true
}

const maxRequestBytes = 8 << 20
