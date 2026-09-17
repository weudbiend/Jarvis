package httpapi

import (
	"html/template"
	"net/http"
)

// handleLanding serves the public page the beta is distributed from
// (README §5 and §71: the APK comes from our own site, not from Google Play).
//
// It is deliberately one small template with no assets: the download URL and the
// install steps are the whole job.
func (s *Server) handleLanding(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "public, max-age=300")
	data := landingData{
		DownloadURL: s.cfg.DownloadURL,
		Version:     s.cfg.AppVersion,
		HasDownload: s.cfg.DownloadURL != "",
	}
	if err := landingTemplate.Execute(w, data); err != nil {
		s.logger.Error("landing render failed", "error", err.Error())
	}
}

type landingData struct {
	DownloadURL string
	Version     string
	HasDownload bool
}

var landingTemplate = template.Must(template.New("landing").Parse(`<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>JARVIS — Android AI assistant</title>
<style>
  :root { color-scheme: dark; }
  body { margin:0; background:#05070d; color:#e6edf7; font:16px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif; }
  main { max-width:640px; margin:0 auto; padding:14vh 20px 80px; }
  h1 { font-size:40px; font-weight:300; letter-spacing:4px; color:#3be8f5; margin:0 0 8px; }
  p.lead { color:#93a2b8; margin:0 0 32px; }
  ol { color:#93a2b8; padding-left:20px; }
  ol b { color:#e6edf7; font-weight:500; }
  .cta { display:inline-block; background:#3be8f5; color:#05070d; text-decoration:none;
         padding:14px 24px; border-radius:10px; font-weight:600; }
  .soon { display:inline-block; border:1px solid #1f2a3c; color:#93a2b8; padding:14px 24px; border-radius:10px; }
  .card { background:#0d121c; border:1px solid #1f2a3c; border-radius:10px; padding:18px 20px; margin:28px 0; }
  footer { color:#5d6b80; font-size:13px; margin-top:48px; }
  a { color:#3be8f5; }
</style>
</head>
<body>
<main>
  <h1>JARVIS</h1>
  <p class="lead">An Android assistant that actually does things on your phone — by voice, in Uzbek, Russian or English.</p>

  {{if .HasDownload}}
    <a class="cta" href="{{.DownloadURL}}">Download the APK{{if .Version}} · {{.Version}}{{end}}</a>
  {{else}}
    <span class="soon">The beta build is not published yet</span>
  {{end}}

  <div class="card">
    <h2 style="font-size:16px;font-weight:500;margin:0 0 10px">Installing</h2>
    <ol>
      <li>Download the APK on your Android phone.</li>
      <li>Open it. Android will ask to <b>allow installing from this source</b> — this is normal for apps outside Google Play.</li>
      <li>Open JARVIS and work through the <b>Permission Center</b>: microphone, accessibility and notification access.</li>
      <li>Sign in, then say <b>“Jarvis”</b>.</li>
    </ol>
  </div>

  <div class="card">
    <h2 style="font-size:16px;font-weight:500;margin:0 0 10px">What it does with your data</h2>
    <p style="color:#93a2b8;margin:0">The wake word is detected on the device. Only what a request needs is sent to the
    server — never your whole screen or notification history. Memory and conversation history stay on the phone unless
    you turn on sync, and you can delete all of it, including the account.</p>
  </div>

  <footer>Beta build. Android only. Not affiliated with Google Play.</footer>
</main>
</body>
</html>`))
