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

Mgeko is an unofficial app. I built it for my own use and it has no link with the people who run mgeko.cc. It is free, has no ads, and collects nothing about you. The series, chapters and comments all come from the site.

## What you can do with it

- Read chapters by scrolling down, or page by page (left to right or right to left), with zoom.
- Pick up where you stopped. The app remembers the page, and if you read on the website too it continues after the furthest chapter.
- Keep a library of the series you follow. It stays in step with the bookmarks of your mgeko.cc account and marks series that have a new chapter.
- Get a phone notification when a series in your library has a new chapter.
- Download chapters and read them without a connection.
- Search the catalogue and filter it by genre, tag, type, status or number of chapters.
- Read and write comments on series and chapters, and react to chapters.
- Send your reading progress to AniList, MyAnimeList or Kitsu.

You can read without an account. The library sync, comments and ratings need a free mgeko.cc account, which you can create from the app.

## Install

You need an Android phone or tablet running Android 8 or later. The app is not on the Play Store, so you install it from a file. It takes about two minutes.

1. On your phone, open the [latest release page](https://github.com/nassim-arifette/mgeko-app/releases/latest).
2. Under "Assets", tap the file whose name ends in `.apk` (for example `mgeko-v3.2.4.apk`). Your browser downloads it.
3. Open the downloaded file, from the browser's download notification or from the Files app.
4. The first time, Android says it blocks installs from this source. Tap "Settings", turn on "Allow from this source", then go back.
5. Tap "Install", then "Open".

If Play Protect shows a warning about an unknown developer, choose "Install anyway". The warning appears because the app does not come from the Play Store.

There is no iPhone version to download.

## Update

When a new version is out, the app tells you when it starts. Tap "Update" and confirm the install. Your library, history and downloads are kept.

You can turn this check off in Settings, under "Check for updates at launch". In that case, install the new `.apk` from the release page over the old one, the same way as the first time.

## Getting started

### Sign in

Tap the round picture at the top right of Home, then "Sign in". Use your mgeko.cc username and password, or "Create account" if you have none. Once you are signed in, your site bookmarks appear in Library on their own.

### Find something to read

Home shows what is trending, new releases, top rated series and the latest updates. The search bar at the top finds a series by name. Browse has the full catalogue. Its "Filters" button narrows it down by genre, tag, type, status and minimum number of chapters.

### Read

Open a series and tap the big button: it says "Start", "Continue" or "Read again" depending on where you are. In the reader, tap the middle of the screen to show or hide the controls. "Mode" switches between vertical scrolling and page by page, and sets the zoom. The chapter's comments are under the last page.

On a series page, tap the heart to add it to your library. Tap the title if it is cut off, and it opens in full.

### Follow your series

Library lists the series you bookmarked, with the latest chapter and a "New" badge when you have not read it. It refreshes when you open the tab. You can also pull the list down.

For phone notifications, open Settings and turn on "Notify new chapters". The app checks about every three hours while the phone is online.

### Read offline

On a series page, tap the download button and choose the next 10 chapters, all unread chapters or everything. Downloaded chapters are in the Downloads tab. In Settings you can limit downloads to Wi-Fi and choose where they are stored: inside the app, or in the `Documents/Mgeko` folder of the phone, which survives a reinstall.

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
