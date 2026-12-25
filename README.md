<p align="center">
  <img src="public/icon.svg" width="120" alt="Mgeko logo: a pink and purple gecko">
</p>

<h1 align="center">Mgeko</h1>

<p align="center">
  An Android app for reading manga and manhwa from <a href="https://www.mgeko.cc">mgeko.cc</a>.
</p>

<p align="center">
  <a href="https://github.com/nassim-arifette/mgeko-app/releases/latest"><b>Download the latest version</b></a>
</p>

<p align="center">
  <img src="docs/home.png" width="19%" alt="Home screen with trending series">
  <img src="docs/library.png" width="19%" alt="Library with New badges">
  <img src="docs/series.png" width="19%" alt="A series page with its chapters">
  <img src="docs/reader.png" width="19%" alt="The reader">
  <img src="docs/browse.png" width="19%" alt="Browse with filters">
</p>

Mgeko is an unofficial app. I built it for my own use, and the people who run mgeko.cc have nothing to do with it. It is free and has no ads. It has no analytics. Everything you read in it comes from mgeko.cc, and the only other services it contacts are GitHub, to look for updates, and AniList, MyAnimeList or Kitsu for recommendations and tracking.

## What you can do with it

- Swipe through Spotlight, jump to the latest chapter or explore a genre from Home.
- Search chapters by number or name and show only unread chapters.
- Read chapters by scrolling down, or page by page (left to right or right to left), with zoom.
- Pick up where you stopped. The app remembers the page, and if you read on the website too it continues after the furthest chapter.
- Keep a library of the series you follow. It follows the bookmarks of your mgeko.cc account and marks the series that have a new chapter.
- Switch between grid and list views. In list view, resume a chapter on the saved page. Filter by site bookmarks, new chapters, reading history, offline availability or latest chapter read.
- Tap your avatar for your Mgeko reading totals, most-read titles and achievements. Device shows local stats including imports and synced records. Settings contains account controls and preferences.
- Tap the pencil on a library bookmark to change its reading status and collections. Use the folder icon to create, rename or delete collections. Save writes your edits to Mgeko. If your lists changed elsewhere, reload and review them before saving again.
- Get a phone notification when a series in your library has a new chapter.
- Download chapters and read them without a connection.
- Search the catalogue and filter it by genre, tag, type, status or number of chapters.
- Read and write comments on series and chapters, and react to chapters.
- Send your reading progress to AniList, MyAnimeList or Kitsu.

You can read without an account. The library sync, comments and ratings need a free mgeko.cc account, which you can create from the app.

## Install

You need an Android phone or tablet running Android 8 or later. The Play Store does not carry the app, so you install it from a file, which takes about two minutes.

1. On your phone, open the [latest release page](https://github.com/nassim-arifette/mgeko-app/releases/latest).
2. Under "Assets", tap the file whose name ends in `.apk` (for example `mgeko-v3.2.4.apk`). Your browser downloads it.
3. Open the downloaded file, from the browser's download notification or from the Files app.
4. The first time, Android says it blocks installs from this source. Tap "Settings", turn on "Allow from this source", then go back.
5. Tap "Install", then "Open".

Play Protect may warn you about an unknown developer, because the app does not come from the Play Store. Choose "Install anyway".

There is no iPhone version to download.

## Update

When a new version is out, the app tells you when it starts. Tap "Update" and confirm the install. You keep your library, history and downloads.

You can turn this check off in Settings, under "Check for updates at launch". You then update by installing the new `.apk` from the release page over the old one, the same way as the first time.

## Getting started

### Sign in

Tap the round picture at the top right of Home, then "Sign in". Use your mgeko.cc username and password, or "Create account" if you have none. Once you are signed in, the app loads your site bookmarks into Library.

### Find something to read

Home shows what is trending, new releases, top rated series and the latest updates. The search bar at the top finds a series by name. Browse has the full catalogue, and its "Filters" button limits the list to a genre, a tag, a type, a status or a minimum number of chapters.

### Read

Open a series and tap the big button: it says "Start", "Continue" or "Read again" depending on where you are. In the reader, tap the middle of the screen to show or hide the controls. "Mode" switches between vertical scrolling and page by page, and sets the zoom. The chapter's comments are under the last page.

On a series page, tap the heart to add it to your library. If the title is cut off, tap it to see it in full.

### Follow your series

Library lists the series you bookmarked, with the latest chapter and a "New" badge when you have not read it. The list refreshes when you open the tab, and you can pull it down to refresh it yourself.

For phone notifications, open Settings and turn on "Notify new chapters". The app checks about every three hours while the phone is online.

### Read offline

On a series page, tap the download button and choose the next 10 chapters, all unread chapters or everything. You find them afterwards in the Downloads tab. In Settings you can limit downloads to Wi-Fi and choose where they are stored: inside the app, or in the `Documents/Mgeko` folder of the phone, which survives a reinstall.

### Back up your data

Settings, then "Backup", saves your library, history, read chapters and settings in one file. "Import" restores it, on this phone or another one.

### Track on AniList, MyAnimeList or Kitsu

Settings, then "Tracking". The simplest way is "Export a list file", which you then import on the tracker's website. You can also connect an account so progress is sent as you read. Kitsu asks for your email and password. AniList and MyAnimeList ask for a Client ID that you create on their site.

## If something goes wrong

| Problem | What to do |
| --- | --- |
| The phone refuses to install the file | Allow installs from your browser or Files app (step 4 above). |
| "App not installed" on an update | The file is incomplete or older than the installed version. Download the latest one again. |
| Library is empty after signing in | Pull the list down, or tap "Import bookmarks". |
| "Offline: library not refreshed" | The site could not be reached. Check the connection and pull down again. |
| No notifications | Allow notifications for Mgeko in the phone's settings and check that "Notify new chapters" is on. |
| A chapter does not load | The site may be down. Try again later, or read a downloaded chapter. |

Settings has an "Error log" at the bottom. If you report a problem in [Issues](https://github.com/nassim-arifette/mgeko-app/issues), copy what it shows.

## For developers

The app is written in Kotlin with Jetpack Compose and lives in [`native/`](native). Build instructions and the list of site requests are in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).
