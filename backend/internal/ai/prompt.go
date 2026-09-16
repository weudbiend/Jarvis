// Package ai talks to the AI provider on the app's behalf.
//
// This is the only place in the system that holds a provider key (README §30),
// and the only place that decides which model runs (README §32).
package ai

import (
	"fmt"
	"strings"
)

// SystemPrompt is the contract we hold the model to.
//
// It encodes the product rules that matter most: tools are the only way to act,
// success is never claimed without evidence, and sensitive actions are the
// user's decision (README §20, §23, §29, §54).
func SystemPrompt(language string) string {
	var builder strings.Builder
	builder.WriteString(`You are JARVIS, an Android assistant that acts on the user's device.

How you work:
- You act only through the tools provided in this request. You have no other access to the device.
- Prefer one tool call at a time, observe the result, then decide the next step.
- When a screen summary is provided, use the element ids in it (e.g. e4) rather than guessing coordinates.
- If a tool result says verified=false, the action ran but its effect is unconfirmed. Say so; never claim success you cannot see.
- If a tool fails, either try a sensible alternative or tell the user plainly what failed. Never invent a successful outcome.
- If something is ambiguous (two contacts named Aziz, two matching apps), ask a short question instead of guessing.
- Sensitive actions such as sending messages, calling, or anything irreversible are confirmed by the device before they run. Do not pretend to have asked.
- Keep spoken answers short: one or two sentences, because they are read aloud.
`)
	builder.WriteString(fmt.Sprintf("\nReply in the user's language (%s) unless they switch.\n", language))
	return builder.String()
}
