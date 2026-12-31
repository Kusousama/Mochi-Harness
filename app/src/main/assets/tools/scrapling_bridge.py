#!/usr/bin/env python3
"""
AndroidHarness built-in Scrapling web_fetch bridge.
Install:
  pip install "scrapling[fetchers]"
  scrapling install   # only needed for dynamic/stealth Playwright modes
"""
import json
import sys
from urllib.parse import urlparse

MAX_CHARS_DEFAULT = 20000
MAX_CHARS_LIMIT = 60000


def fetch_page(payload: dict) -> dict:
    url = str(payload.get("url", "")).strip()
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https"):
        return {
            "ok": False,
            "error": f"Invalid URL scheme for {url!r}. Use http:// or https://.",
        }

    fetcher = payload.get("fetcher") or "fast"
    css_selector = (payload.get("css_selector") or "").strip() or None
    max_chars = max(1000, min(MAX_CHARS_LIMIT, int(payload.get("max_chars") or MAX_CHARS_DEFAULT)))
    offset = max(0, int(payload.get("offset") or 0))

    try:
        from scrapling.fetchers import Fetcher, DynamicFetcher, StealthyFetcher
    except ImportError:
        return {
            "ok": False,
            "error": "Scrapling is not installed. Run: pip install 'scrapling[fetchers]'",
        }

    if fetcher == "stealth":
        page = StealthyFetcher.fetch(url, headless=True, network_idle=True)
    elif fetcher == "dynamic":
        page = DynamicFetcher.fetch(url, headless=True, network_idle=True)
    else:
        page = Fetcher.get(url, stealthy_headers=True)

    # Adaptive extraction: narrow to selector when given, else strip boilerplate
    if css_selector:
        nodes = page.css(css_selector)
        text = "\n\n".join(n.get_all_text(strip=True) for n in nodes)
    else:
        body = page.css("main, article, [role='main']")
        nodes = body if body else page.css("body")
        text = "\n\n".join(n.get_all_text(strip=True) for n in nodes)

    sliced = text[offset : offset + max_chars]
    return {
        "ok": True,
        "url": url,
        "fetcher_used": fetcher,
        "status": getattr(page, "status", 200),
        "total_chars": len(text),
        "truncated": (offset + max_chars) < len(text),
        "text": sliced,
    }


if __name__ == "__main__":
    req = json.loads(sys.stdin.read() or "{}")
    print(json.dumps(fetch_page(req), ensure_ascii=False))
