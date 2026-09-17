package adminui

import (
	"embed"
	"fmt"
	"html/template"
	"net/http"
)

//go:embed templates
var templateFS embed.FS

// Each page is parsed together with the layout into its own set.
//
// One shared set would not work: every page defines "content", and the last one
// parsed would win.
type templateSet map[string]*template.Template

var pages = []string{"login", "dashboard", "users", "settings", "error"}

var templateFuncs = template.FuncMap{
	"usd":   formatUSD,
	"count": formatCount,
	"int":   func(value int) string { return formatCount(int64(value)) },
	"pct": func(value float64) string {
		if value <= 0 {
			return "—"
		}
		return fmt.Sprintf("%.1f%%", value)
	},
}

func parseTemplates() (templateSet, error) {
	layout, err := templateFS.ReadFile("templates/layout.html")
	if err != nil {
		return nil, err
	}

	set := make(templateSet, len(pages))
	for _, page := range pages {
		body, err := templateFS.ReadFile("templates/" + page + ".html")
		if err != nil {
			return nil, fmt.Errorf("read %s: %w", page, err)
		}
		parsed, err := template.New(page).Funcs(templateFuncs).Parse(string(layout) + string(body))
		if err != nil {
			return nil, fmt.Errorf("parse %s: %w", page, err)
		}
		set[page] = parsed
	}
	return set, nil
}

func (s *Server) renderPage(w http.ResponseWriter, page string, data any) error {
	parsed, ok := s.templates[page]
	if !ok {
		return fmt.Errorf("unknown page %q", page)
	}
	return parsed.ExecuteTemplate(w, "layout", data)
}
