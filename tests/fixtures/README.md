# Fixtures

Responses recorded from https://www.mgeko.cc on 2026-12-03, signed out, with the User-Agent of the dev proxy (`vite.config.ts`).

| File | Request |
| --- | --- |
| `most-viewed.json` | `/api/most-viewed/?period=1d` |
| `browse-latest.json` | `/browse-comics/data/?page=1&sort=latest&safe_mode=1` |
| `autocomplete.html` | `/autocomplete?term=wizard` |
| `series.html` | `/manga/the-shepherd-wizard/` |
| `all-chapters.html` | `/manga/the-shepherd-wizard/all-chapters/` |
| `series-wolf.html` | `/manga/7ln9-the-wolf-s-forest/` (comment slug differs from the URL slug) |
| `reader.html` | `/reader/en/the-shepherd-wizard-chapter-45-eng-li/` |
| `comments.json` | `/cmt/get/comments/?mode=preview&inline_replies=1&page=1&slug=the-shepherd-wizard&sort=top` |
| `latest-feed.html` | `/jumbo/manga/` (latest releases) |
| `all-chapters-logged-in.html` | Hand-written from a real signed-in excerpt of `/manga/the-shepherd-wizard/all-chapters/` |

To refresh one: `curl -A "<User-Agent>" -e https://www.mgeko.cc/ -o tests/fixtures/<file> "https://www.mgeko.cc<request>"`, then update the expected values in the tests.
