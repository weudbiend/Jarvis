package ai

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"time"
)

// SearchResult is one web result handed back to the device (README §25).
type SearchResult struct {
	Title   string `json:"title"`
	URL     string `json:"url"`
	Snippet string `json:"snippet"`
}

// Searcher performs web queries server-side. The model never gets raw network
// access; it gets this tool's results.
type Searcher struct {
	endpoint   string
	apiKey     string
	httpClient *http.Client
}

func NewSearcher(endpoint, apiKey string) *Searcher {
	return &Searcher{
		endpoint:   endpoint,
		apiKey:     apiKey,
		httpClient: &http.Client{Timeout: 15 * time.Second},
	}
}

// Configured reports whether a search provider has been set up. When it has
// not, the API says so instead of returning invented results.
func (s *Searcher) Configured() bool { return s.endpoint != "" && s.apiKey != "" }

func (s *Searcher) Search(ctx context.Context, query, language string, limit int) ([]SearchResult, error) {
	if !s.Configured() {
		return nil, fmt.Errorf("no search provider configured")
	}
	if limit <= 0 || limit > 10 {
		limit = 5
	}

	endpoint, err := url.Parse(s.endpoint)
	if err != nil {
		return nil, err
	}
	parameters := endpoint.Query()
	parameters.Set("q", query)
	parameters.Set("count", fmt.Sprint(limit))
	if language != "" {
		parameters.Set("lang", language)
	}
	endpoint.RawQuery = parameters.Encode()

	request, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint.String(), nil)
	if err != nil {
		return nil, err
	}
	request.Header.Set("Authorization", "Bearer "+s.apiKey)
	request.Header.Set("Accept", "application/json")

	response, err := s.httpClient.Do(request)
	if err != nil {
		return nil, err
	}
	defer response.Body.Close()

	if response.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("search provider returned http %d", response.StatusCode)
	}

	var payload struct {
		Results []SearchResult `json:"results"`
	}
	body, err := io.ReadAll(io.LimitReader(response.Body, 1<<20))
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return nil, fmt.Errorf("decode search response: %w", err)
	}
	if len(payload.Results) > limit {
		payload.Results = payload.Results[:limit]
	}
	return payload.Results, nil
}
