# Herafi DZ

Herafi DZ is an Android prototype for discovering craftsmen and service workers in Algeria. It provides a local directory with search, Wilaya and trade filters, sorting, saved workers, ratings, local account flows, and direct phone/WhatsApp contact.

## Current scope

The current version is a **local-first Android application with Supabase synchronization**. Room remains the local source for responsive offline behavior, while Supabase provides authentication, shared craftsmen, reviews, service requests, storage, and synchronization. Firebase is not used.

The application supports two roles in one APK: customer and craftsman. Authentication is being standardized on Algerian phone numbers with Supabase SMS OTP. The initial release does not display prices, and the Web Admin panel and background push notifications remain deferred.

## Architecture

- `MainActivity` creates the Compose content and hosts `HomeScreen`.
- `MainViewModel` owns UI state, filters, OTP authentication flow, bookmarks, worker registration, ratings, and service-request navigation.
- `CraftsmanRepository`, `ServiceRequestRepository`, and `UserRepository` isolate local and remote data operations.
- Room stores the local cache, offline queue, craftsmen, reviews, bookmarks, service requests, and user profile shadow records.
- `SupabaseApi` and `SupabaseAuthApi` communicate with the public Supabase REST/Auth APIs using the publishable anonymous key and the authenticated user token only.
- Compose components render search, cards, detail sheets, phone OTP authentication, ratings, service requests, and craftsman registration.
- `ROADMAP_AR.md` contains the detailed remaining phases and the current Supabase security review.

## Development requirements

The project requires Android Studio with an Android SDK matching the configured compile and target SDK, Java 11-compatible project settings, Kotlin, Android Gradle Plugin, and the dependencies declared in `gradle/libs.versions.toml`. The repository currently does not contain a Gradle Wrapper, so adding the wrapper in the development environment is recommended before onboarding contributors or enabling CI.

Recommended local commands after the Gradle Wrapper is generated:

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

## Security status

Firebase has been removed from the Android build. Supabase Auth is the intended authentication provider, with phone ownership verified through SMS OTP. Session tokens are kept in encrypted Android preferences, and the client never contains a `service_role` key. The Supabase project has RLS protections and a `service_request_candidates` model for multi-craftsman dispatch.

Before a production release, enable a real SMS provider, leaked-password protection where applicable, review the `public.is_admin()` security-definer function and its RLS dependencies, and keep personal phone/WhatsApp data covered by consent, privacy, and deletion processes. Never commit `.env`, `local.properties`, keystores, or service-role credentials.

## Product roadmap

The detailed remaining plan is maintained in [`ROADMAP_AR.md`](ROADMAP_AR.md). The immediate sequence is to validate real SMS OTP delivery, test offline-first synchronization and duplicate prevention, harden search and multilingual UI behavior, verify rating integrity, add automated tests and a release build, then treat background push notifications and the Web Admin panel as deferred phases.

## Contribution rules

Keep UI code in Compose components, keep business logic in repositories or ViewModels, avoid putting secrets in source control, add tests for every new data operation, and document schema changes with Room migrations. Do not describe local demo data as verified marketplace data.

## Repository analysis

A detailed Arabic analysis is available in [`Herafi-DZ-تحليل-شامل.md`](Herafi-DZ-تحليل-شامل.md). It records the current capabilities, limitations, security findings, and implementation priorities.
