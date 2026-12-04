# Developer notes

The app people install is the native Android app in [`native/`](../native) (Kotlin, Jetpack Compose). The root of the repository still holds the earlier Capacitor version, which the rest of this page describes. The iOS project is on the [`ios` branch](https://github.com/nassim-arifette/mgeko-app/tree/ios).

## Native app

Requires JDK 21 and the Android SDK (`ANDROID_HOME`).

```bash
cd native
./gradlew testDebugUnitTest
./gradlew assembleDebug
# -> native/app/build/outputs/apk/debug/app-debug.apk
```

A release build is signed when `MGEKO_KEYSTORE_FILE`, `MGEKO_KEYSTORE_PASSWORD`, `MGEKO_KEY_ALIAS` and `MGEKO_KEY_PASSWORD` are set. Pushing a `vX.Y.Z` tag runs `.github/workflows/release.yml`, which builds the signed APK and attaches it to the GitHub release when the matching repository secrets exist.

## Capacitor app (earlier version)

Unofficial Android reader for [mgeko.cc](https://www.mgeko.cc), built with Vite, TypeScript and Capacitor.

- Home (trending, new, top rated, latest updates), browse with search, sort, filters and genres.
- Series pages with chapters and series comments; reader (vertical or page by page, LTR/RTL, zoom) with chapter comments and reactions under the last page.
- Searchable library showing the latest chapter, its age and a New badge, history, offline downloads (app storage or `Documents/Mgeko`, optional Wi-Fi only).
- mgeko account: sign in / sign up, two-way sync of bookmarks and viewed chapters, comment notifications, rating, profile.
- Android notifications for new chapters, file backup / restore, in-app updates from GitHub releases, tablet layout.
- Tracking: export of your progress as a MyAnimeList list file (also imported by AniList and Kitsu), and optional direct progress sync to AniList, MyAnimeList and Kitsu.

The iOS version (Capacitor Xcode project) is kept on the [`ios` branch](https://github.com/nassim-arifette/mgeko-app/tree/ios).

## Site requests used

| Purpose                            | Request                                                                                                                                                                                                                                                                         |
| ---------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Trending                           | `GET /api/most-viewed/?period=1d\|1w\|1m` (JSON)                                                                                                                                                                                                                                |
| Catalogue / search / filters       | `GET /browse-comics/data/?page=&sort=&q=&type=&status=&include_genres=&exclude_genres=&safe_mode=` (JSON + HTML) · `GET /autocomplete?term=`                                                                                                                                    |
| Series                             | `GET /manga/{slug}/` · chapters `GET /manga/{slug}/all-chapters/`                                                                                                                                                                                                               |
| Chapter                            | `GET /reader/en/{chapter}/` → images `imgsrv5.com/sv2/...` (fallback `images.mgeko.cc`)                                                                                                                                                                                         |
| Session                            | `GET /usercheck/` · `POST /portal/api/login/` (`user`, `pass`, CSRF) · `POST /portal/api/signup/` · `POST /portal/api/logout/`                                                                                                                                                  |
| Account bookmarks                  | `POST /api/v1/addbookmark/` · `POST /api/v1/bookmarkremovel/` (`{manga_id}`) · `GET /portal/bookmark/?page=`                                                                                                                                                                    |
| Viewed chapters                    | `POST /chapter/changeview/` (`{chapterId}`, toggle)                                                                                                                                                                                                                             |
| Comments                           | `GET /cmt/get/comments/` · `POST /cmt/new/comment/` · `/cmt/new/reply/` · `/cmt/edit/comment/` · `/cmt/delete/comment/` · `/cmt/add/comment/like/` · `/cmt/add/comment/dislike/`                                                                                                |
| Reactions / rating                 | `GET\|POST /cmt/chapters/{n}/reactions/` · `POST /put/manga/ratings/`                                                                                                                                                                                                           |
| Notifications                      | `GET /cmt/get/notifications/` · `POST /cmt/notifications/read/` · `/read/all/` · `/delete/`                                                                                                                                                                                     |
| Recommendations                    | `GET /get/recommendation/?manga_id=` (site picks) · `browse-comics/data` per genre or tag · `/manga/{slug}/` for votes and tags · AniList public GraphQL (optional), ranked in the app by `src/recommend/score.ts`, the last 6 places going to less known but well rated series |
| Latest releases (background check) | `GET /jumbo/manga/?results=N&filter=All`                                                                                                                                                                                                                                        |

On Android, requests go through `CapacitorHttp` (no CORS, shared cookies). In a browser (`npm run dev`) they go through the Vite proxy (`/mg`, `/img5`, `/imgcdn`).

## Development

```bash
npm install
npm run dev          # http://localhost:5173
npm run typecheck
```

## APK

Requires JDK 17 and the Android SDK (`ANDROID_HOME`).

```bash
npm run build && npx cap sync android
cd android && ./gradlew assembleDebug
# -> android/app/build/outputs/apk/debug/app-debug.apk
```
