# Contributing to JARVIS

## Read both contracts first

Two documents govern this repository, and both are meant to be read in full
before any change, however small:

1. **`README`** — the product specification: what JARVIS is and what it must do.
2. **`docs/MASTER_INSTRUCTION.md`** — the engineering contract: how the work is
   done, and how it must be reported.

Then read `docs/FEATURE_STATUS.md` to see what is actually implemented, what is
merely written, and what has never run on a device. Do not assume something
works because the code exists.

## The rules that are not negotiable

* Keep native Android integration. Do not replace it with a cross-platform
  framework (README §1).
* Do not remove working features to make an implementation simpler
  (README §48).
* Never hardcode secrets, and never put an AI provider key in the app
  (README §30).
* Never claim an action succeeded without verifying it (README §29, §54).
* Sensitive actions keep their confirmation (README §23).
* User-facing text belongs in string resources, translated into Uzbek, Russian
  and English — never as Kotlin literals (master instruction §42).
* Never mark a feature complete that has not been run. Use the vocabulary in
  `docs/FEATURE_STATUS.md`, and say "implemented but untested" when that is the
  truth (master instruction §81).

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
feature actually tried on a real device — and update `docs/FEATURE_STATUS.md`
and `CHANGELOG.md` to match what you really did (master instruction §51, §52).

## Style

Kotlin: official style, coroutines rather than blocking calls, explicit error
handling, no swallowed exceptions. Go: `gofmt`, standard library first, errors
wrapped with context.
