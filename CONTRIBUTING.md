# Contributing to JARVIS

## Read the README first

The README is the product specification and the architectural contract
(README §1). Read it fully before changing anything, including when the change
looks small.

## The rules that are not negotiable

* Keep native Android integration. Do not replace it with a cross-platform
  framework (README §1).
* Do not remove working features to make an implementation simpler
  (README §48).
* Never hardcode secrets, and never put an AI provider key in the app
  (README §30).
* Never claim an action succeeded without verifying it (README §29, §54).
* Sensitive actions keep their confirmation (README §23).

## Adding a tool

1. Implement `Tool` in the module that owns the capability
   (`:core:accessibility`, `:core:device`, `:core:notifications`, `:data`).
2. Declare its `ToolSpec`: parameters, `requiredCapabilities`, `sensitivity`,
   `verification` and whether it works offline.
3. Register it in `AppContainer`.
4. If it needs a new permission, add it to `PermissionCatalog` with a rationale
   and instructions — the Permission Center renders both.
5. Add a unit test. Tool behaviour is testable without an emulator.

## Before opening a pull request

```bash
./gradlew test assembleDebug
cd backend && make lint test
```

Then check the README §60 "definition of done" list: permissions handled, error
states handled, lifecycle handled, security considered, docs updated, and the
feature actually tried on a real device.

## Style

Kotlin: official style, coroutines rather than blocking calls, explicit error
handling, no swallowed exceptions. Go: `gofmt`, standard library first, errors
wrapped with context.
