package ai

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"time"
)

var ErrProviderUnavailable = errors.New("ai provider unavailable")

// Client is a minimal OpenAI-compatible chat client.
//
// Only the parts JARVIS needs are implemented — chat completions with tool
// calling and image input — which keeps the dependency surface small
// (README §46 rule 3).
type Client struct {
	apiKey     string
	baseURL    string
	httpClient *http.Client
}

func NewClient(apiKey, baseURL string) *Client {
	return &Client{
		apiKey:  apiKey,
		baseURL: baseURL,
		httpClient: &http.Client{
			Timeout: 60 * time.Second,
		},
	}
}

type Message struct {
	Role       string     `json:"role"`
	Content    any        `json:"content,omitempty"`
	ToolCalls  []ToolCall `json:"tool_calls,omitempty"`
	ToolCallID string     `json:"tool_call_id,omitempty"`
	Name       string     `json:"name,omitempty"`
}

type ToolCall struct {
	ID       string       `json:"id"`
	Type     string       `json:"type"`
	Function FunctionCall `json:"function"`
}

type FunctionCall struct {
	Name      string `json:"name"`
	Arguments string `json:"arguments"`
}

type Tool struct {
	Type     string         `json:"type"`
	Function ToolDefinition `json:"function"`
}

type ToolDefinition struct {
	Name        string          `json:"name"`
	Description string          `json:"description"`
	Parameters  json.RawMessage `json:"parameters"`
}

type ChatRequest struct {
	Model       string    `json:"model"`
	Messages    []Message `json:"messages"`
	Tools       []Tool    `json:"tools,omitempty"`
	ToolChoice  string    `json:"tool_choice,omitempty"`
	Temperature float32   `json:"temperature"`
	MaxTokens   int       `json:"max_tokens,omitempty"`
}

type ChatResponse struct {
	Choices []struct {
		Message      Message `json:"message"`
		FinishReason string  `json:"finish_reason"`
	} `json:"choices"`
	Usage struct {
		PromptTokens     int `json:"prompt_tokens"`
		CompletionTokens int `json:"completion_tokens"`
		// Of PromptTokens, how many were served from or written to the prompt
		// cache. They are part of the total but are not billed at the input
		// rate: a read is a tenth of it, a write a quarter more. Counting them
		// as ordinary input is what made a month of use look four times its
		// real price on the usage screen.
		CacheReadTokens  int `json:"cache_read_tokens,omitempty"`
		CacheWriteTokens int `json:"cache_write_tokens,omitempty"`
	} `json:"usage"`
	Error *struct {
		Message string `json:"message"`
		Type    string `json:"type"`
	} `json:"error,omitempty"`
}

func (c *Client) Chat(ctx context.Context, request ChatRequest) (ChatResponse, error) {
	if c.apiKey == "" {
		return ChatResponse{}, ErrProviderUnavailable
	}

	body, err := json.Marshal(request)
	if err != nil {
		return ChatResponse{}, err
	}

	httpRequest, err := http.NewRequestWithContext(
		ctx, http.MethodPost, c.baseURL+"/chat/completions", bytes.NewReader(body))
	if err != nil {
		return ChatResponse{}, err
	}
	httpRequest.Header.Set("Content-Type", "application/json")
	httpRequest.Header.Set("Authorization", "Bearer "+c.apiKey)

	response, err := c.httpClient.Do(httpRequest)
	if err != nil {
		return ChatResponse{}, fmt.Errorf("%w: %v", ErrProviderUnavailable, err)
	}
	defer response.Body.Close()

	payload, err := io.ReadAll(io.LimitReader(response.Body, maxResponseBytes))
	if err != nil {
		return ChatResponse{}, err
	}

	var parsed ChatResponse
	if err := json.Unmarshal(payload, &parsed); err != nil {
		return ChatResponse{}, fmt.Errorf("decode provider response: %w", err)
	}
	if response.StatusCode != http.StatusOK {
		message := "provider error"
		if parsed.Error != nil {
			message = parsed.Error.Message
		}
		return ChatResponse{}, fmt.Errorf("%w: http %d: %s", ErrProviderUnavailable, response.StatusCode, message)
	}
	if len(parsed.Choices) == 0 {
		return ChatResponse{}, fmt.Errorf("%w: provider returned no choices", ErrProviderUnavailable)
	}
	return parsed, nil
}

// ImageContent builds the multimodal content block used for screen analysis
// (README §18).
func ImageContent(question, base64PNG string) []map[string]any {
	prompt := question
	if prompt == "" {
		prompt = "Describe what is on this Android screen and which elements can be interacted with."
	}
	return []map[string]any{
		{"type": "text", "text": prompt},
		{"type": "image_url", "image_url": map[string]string{
			"url": "data:image/png;base64," + base64PNG,
		}},
	}
}

const maxResponseBytes = 8 << 20
