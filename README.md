# Mgeko (personal app)

Unofficial Android reader for [mgeko.cc](https://www.mgeko.cc), built with Vite, TypeScript and Capacitor.

- Home (trending, new, top rated, latest updates), browse with search, sort, filters and genres.
- Series pages with chapters and series comments; reader (vertical or page by page, LTR/RTL, zoom) with chapter comments and reactions under the last page.
- Searchable library showing the latest chapter, its age and a New badge, history, offline downloads (app storage or `Documents/Mgeko`, optional Wi-Fi only).
- mgeko account: sign in / sign up, two-way sync of bookmarks and viewed chapters, comment notifications, rating, profile.
- Android notifications for new chapters, file backup / restore, in-app updates from GitHub releases, tablet layout.
- Tracking: export of your progress as a MyAnimeList list file (also imported by AniList and Kitsu), and optional direct progress sync to AniList, MyAnimeList and Kitsu.

## iOS (iPhone and iPad)

The same code runs on iOS through the Xcode project in `ios/`. It needs a Mac with Xcode 16 or later:

```sh
npm ci
npm run ios:open   # builds the web code, syncs it and opens Xcode
```

In Xcode, select the `App` target, choose your team under Signing & Capabilities, then run on a simulator or a device. With a free Apple account the app must be reinstalled every 7 days; TestFlight needs the paid developer program.

Differences from Android: no in-app updater (iOS does not allow installing a release file) and no background check for new chapters. Downloads saved to "Files app" appear under On My iPhone › Mgeko. CI builds the project for the simulator on every push; it has not been run on a device yet.

## Site requests used

| Purpose                            | Request                                                                                                                                                                          |
| ---------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Trending                           | `GET /api/most-viewed/?period=1d\|1w\|1m` (JSON)                                                                                                                                 |
| Catalogue / search / filters       | `GET /browse-comics/data/?page=&sort=&q=&type=&status=&include_genres=&exclude_genres=&safe_mode=` (JSON + HTML) · `GET /autocomplete?term=`                                     |
| Series                             | `GET /manga/{slug}/` · chapters `GET /manga/{slug}/all-chapters/`                                                                                                                |
| Chapter                            | `GET /reader/en/{chapter}/` → images `imgsrv5.com/sv2/...` (fallback `images.mgeko.cc`)                                                                                          |
| Session                            | `GET /usercheck/` · `POST /portal/api/login/` (`user`, `pass`, CSRF) · `POST /portal/api/signup/` · `POST /portal/api/logout/`                                                   |
| Account bookmarks                  | `POST /api/v1/addbookmark/` · `POST /api/v1/bookmarkremovel/` (`{manga_id}`) · `GET /portal/bookmark/?page=`                                                                     |
| Viewed chapters                    | `POST /chapter/changeview/` (`{chapterId}`, toggle)                                                                                                                              |
| Comments                           | `GET /cmt/get/comments/` · `POST /cmt/new/comment/` · `/cmt/new/reply/` · `/cmt/edit/comment/` · `/cmt/delete/comment/` · `/cmt/add/comment/like/` · `/cmt/add/comment/dislike/` |
| Reactions / rating                 | `GET\|POST /cmt/chapters/{n}/reactions/` · `POST /put/manga/ratings/`                                                                                                            |
| Notifications                      | `GET /cmt/get/notifications/` · `POST /cmt/notifications/read/` · `/read/all/` · `/delete/`                                                                                      |
| Recommendations                    | `GET /get/recommendation/?manga_id=` (site picks) · one `browse-comics/data` query per genre, ranked in the app                                                                  |
| Latest releases (background check) | `GET /jumbo/manga/?results=N&filter=All`                                                                                                                                         |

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
