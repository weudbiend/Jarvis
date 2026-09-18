package httpapi

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// A newer app must keep working against a server that has not been updated yet.
//
// The phone and the server update separately, so every upgrade has a window
// where the app sends fields the server has never heard of. While the decoder
// rejected those, that window was not a degraded assistant — it was a dead one:
// every message the user typed came back as "the server answered with error
// 400", with nothing pointing at the real cause.
func TestDecodeIgnoresFieldsFromANewerClient(t *testing.T) {
	body := `{
		"conversation_id": "c1",
		"message": "привет как дела",
		"language": "ru-RU",
		"tier": "reasoning",
		"tools": [],
		"a_field_this_server_has_never_heard_of": ["anything at all"]
	}`

	var request assistantMessageRequest
	recorder := httptest.NewRecorder()
	httpRequest := httptest.NewRequest(http.MethodPost, "/api/v1/assistant/message", strings.NewReader(body))

	if !decodeJSON(recorder, httpRequest, &request) {
		t.Fatalf("an unknown field was rejected with %d: %s", recorder.Code, recorder.Body.String())
	}
	if request.Message != "привет как дела" {
		t.Errorf("message = %q, so the fields the server does know were not read", request.Message)
	}
	if request.ConversationID != "c1" {
		t.Errorf("conversation_id = %q", request.ConversationID)
	}
}

// Ignoring unknown fields is not ignoring broken input: a body that is not JSON
// at all is still a 400, because there is nothing to act on.
func TestDecodeStillRejectsMalformedBodies(t *testing.T) {
	var request assistantMessageRequest
	recorder := httptest.NewRecorder()
	httpRequest := httptest.NewRequest(http.MethodPost, "/api/v1/assistant/message", strings.NewReader("{not json"))

	if decodeJSON(recorder, httpRequest, &request) {
		t.Fatal("a malformed body was accepted")
	}
	if recorder.Code != http.StatusBadRequest {
		t.Errorf("status = %d, want 400", recorder.Code)
	}
}
