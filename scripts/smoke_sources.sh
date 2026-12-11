#!/usr/bin/env bash
# Live smoke test for every source this fork talks to. Read-only HTTP checks: it never scrapes video, it only proves
# each catalogue/search/stream endpoint still answers, so a dead source shows up in one line instead of at runtime.
#
#   ./scripts/smoke_sources.sh            # all checks
#   ./scripts/smoke_sources.sh a3 3s      # only the named sources
#
# Exit code 1 when any check fails. Uses curl only (no jq) so it also runs in Termux.
set -uo pipefail

UA="Mozilla/5.0 (Linux; Android 13) Chrome/124.0 Mobile Safari/537.36"
AS_ID="android-app2"
# Public client credentials of the com.anslayer app (see AnimeSlayerSource.kt); they only gate the public catalogue.
AS_SECRET="7befba6263cc14c90d2f1d6da2c5cf9b251bfbbd"

pass=0; fail=0; skip=0
ok()   { printf '  \033[32mOK\033[0m   %-46s %s\n' "$1" "$2"; pass=$((pass+1)); }
bad()  { printf '  \033[31mFAIL\033[0m %-46s %s\n' "$1" "$2"; fail=$((fail+1)); }
note() { printf '  ---- %-46s %s\n' "$1" "$2"; }

# code URL [extra curl args...]
code() {
  local url="$1"; shift
  curl -sL -o /dev/null --max-time 25 -A "$UA" -w '%{http_code}' "$@" "$url"
}

# reachable() distinguishes "no DNS/TLS/connection" from "the source refused us" (403/429/503), which is normal for
# Cloudflare-fronted catalogues and must not fail the run.
reachable() { # label url
  local label="$1" url="$2" got
  got="$(code "$url")"
  case "$got" in
    2*|3*) ok "$label" "HTTP $got" ;;
    403|429|503) printf '  \033[33mWARN\033[0m %-46s %s\n' "$label" "reachable but refused (HTTP $got)" ;;
    000) bad "$label" "unreachable" ;;
    *) note "$label" "HTTP $got (reachable)" ;;
  esac
}

want() { # label url expected [args...]
  local label="$1" url="$2" expect="$3"; shift 3
  local got; got="$(code "$url" "$@")"
  if [ "$got" = "$expect" ]; then ok "$label" "HTTP $got"; else bad "$label" "HTTP $got (want $expect) $url"; fi
}

want_some() { # label url [args...] -> any 2xx
  local label="$1" url="$2"; shift 2
  local got; got="$(code "$url" "$@")"
  case "$got" in 2*) ok "$label" "HTTP $got" ;; *) bad "$label" "HTTP $got $url" ;; esac
}

json_has() { # label url needle [args...]
  local label="$1" url="$2" needle="$3"; shift 3
  local body; body="$(curl -sL --max-time 25 -A "$UA" "$@" "$url")"
  case "$body" in
    *"$needle"*) ok "$label" "payload contains $needle" ;;
    *) bad "$label" "payload lacks $needle: $(printf '%s' "$body" | head -c 120)" ;;
  esac
}

selected() { [ "$#" -eq 0 ] && return 0; local s; for s in "$@"; do [ "$s" = "$1" ] && return 0; done; return 1; }

SEL=("$@")
run() { [ "${#SEL[@]}" -eq 0 ] && return 0; local n; for n in "${SEL[@]}"; do [ "$n" = "$1" ] && return 0; done; return 1; }

echo "AniArab source smoke test — $(date -u '+%Y-%m-%d %H:%M UTC')"

# ---------------------------------------------------------------- Anime3rb (a3)
if run a3; then
  echo "a3  Anime3rb (anime3rb.com)"
  json_has "a3 catalogue"  "https://anime3rb.com/api/v1/titles?page=1" '"slug"'
  json_has "a3 search"     "https://anime3rb.com/api/v1/search?q=naruto" '"plot_summary"'
  json_has "a3 genres"     "https://anime3rb.com/api/v1/genres" '"slug"'
  json_has "a3 detail+eps" "https://anime3rb.com/api/v1/titles/one-piece" '"episodes"'
  json_has "a3 home rails" "https://anime3rb.com/api/v1/home" '"sections"'
  # stream chain: episode page -> signed player -> mp4 tiers (old episodes may have lost their file).
  # The page ships its JSON HTML-escaped (&quot;) and slash-escaped (\/), exactly what
  # Anime3rbParse.unescapeEntities() undoes in the app, so the same two substitutions are applied here.
  last_ep="$(curl -sL --max-time 25 -A "$UA" 'https://anime3rb.com/api/v1/titles/one-piece' | grep -oE '"number":[0-9]+' | tail -1 | cut -d: -f2)"
  last_ep="${last_ep:-1180}"
  ep_page="$(curl -sL --max-time 25 -A "$UA" "https://anime3rb.com/episode/one-piece/$last_ep" \
    | sed 's/&quot;/"/g' | sed 's@\\/@/@g')"
  # the query separator arrives as &amp; inside the JSON blob
  player="$(printf '%s' "$ep_page" | grep -oE '"video_url":"https://video\.vid3rb\.com[^"]*' | head -1 | cut -d '"' -f4 | sed 's/&amp;/\&/g')"
  if [ -n "$player" ]; then
    ok "a3 episode -> player url" "ep $last_ep, signed url found"
    # the player ships its source list with escaped slashes (https:\/\/video.vid3rb.com\/video\/…)
    tiers="$(curl -sL --max-time 25 -A "$UA" -H "Referer: https://anime3rb.com/episode/one-piece/$last_ep" "$player" | grep -c 'vid3rb\.com')"
    [ "$tiers" -ge 1 ] && ok "a3 player -> mp4 tiers" "$tiers tier(s)" || bad "a3 player -> mp4 tiers" "no mp4 in player page"
  else
    bad "a3 episode -> player url" "no video_url on the episode page"
  fi
fi

# ---------------------------------------------------------------- 3asq (3s)
if run 3s; then
  echo "3s  3asq (3asq.online, Madara)"
  json_has "3s search (ajax)" "https://3asq.online/wp-admin/admin-ajax.php" '"title"' -X POST -d 'action=wp-manga-search-manga&title=naruto'
  json_has "3s archive page"  "https://3asq.online/manga/page/1/?m_orderby=latest" 'page-item-detail'
  json_has "3s detail"        "https://3asq.online/manga/naruto/" 'manga-excerpt'
  json_has "3s chapters (ajax)" "https://3asq.online/manga/naruto/ajax/chapters/?t=1" 'wp-manga-chapter' -X POST
  json_has "3s reader page"   "https://3asq.online/manga/one-piece/1201-1/" 'wp-manga-chapter-img'
fi

# ---------------------------------------------------------------- Anime Slayer (as)
if run as; then
  echo "as  Anime Slayer (anslayer.com/anime/public)"
  H=(-H "Client-Id: $AS_ID" -H "Client-Secret: $AS_SECRET" -H 'Accept: application/json')
  json_has "as config"     "https://anslayer.com/anime/public/configs/get-android-config" '"response"' "${H[@]}"
  json_has "as genres"     "https://anslayer.com/anime/public/animes/get-anime-dropdowns" '"anime_genres"' "${H[@]}"
  json_has "as catalogue"  "https://anslayer.com/anime/public/animes/get-published-animes?json=%7B%22_offset%22%3A0%2C%22_limit%22%3A3%2C%22_order_by%22%3A%22latest_first%22%2C%22list_type%22%3A%22anime_list%22%2C%22just_info%22%3A%22Yes%22%7D" '"anime_name"' "${H[@]}"
  json_has "as search"     "https://anslayer.com/anime/public/animes/get-published-animes?json=%7B%22_offset%22%3A0%2C%22_limit%22%3A3%2C%22list_type%22%3A%22filter%22%2C%22anime_name%22%3A%22naruto%22%2C%22just_info%22%3A%22Yes%22%7D" '"anime_name"' "${H[@]}"
  json_has "as detail+eps" "https://anslayer.com/anime/public/anime/get-anime-details?anime_id=14631&fetch_episodes=Yes&more_info=No" '"anime_description"' "${H[@]}"
  # stream chain: fresh relays (episodes/get-episodes-new) -> muilt relay -> real host pages (streamtape/vinovo/firestream)
  latest_json="$(curl -sL --max-time 25 -A "$UA" "${H[@]}" \
    -G --data-urlencode 'json={"_offset":0,"_limit":1,"list_type":"latest_episodes","just_info":"Yes"}' \
    "https://anslayer.com/anime/public/animes/get-published-animes")"
  aid="$(printf '%s' "$latest_json" | grep -oE '"anime_id":"[0-9]+' | head -1 | cut -d'"' -f4)"
  eid="$(printf '%s' "$latest_json" | grep -oE '"latest_episode_id":"[0-9]+' | head -1 | cut -d'"' -f4)"
  if [ -n "$aid" ] && [ -n "$eid" ]; then
    ok "as latest ids" "anime $aid / episode $eid"
    # the API escapes its slashes: \/ -> / before matching
    relay="$(curl -sL --max-time 25 -A "$UA" "${H[@]}" \
      -X POST --data-urlencode "json={\"anime_id\":$aid,\"episode_id\":$eid}" \
      "https://anslayer.com/anime/public/episodes/get-episodes-new" \
      | sed 's#\\/#/#g' \
      | grep -oE 'https://anslayer\.com/la/public/api/f2\?n=[^"]+' | head -1 | sed 's#\\\\#%5C#g')"
    if [ -n "$relay" ]; then
      ok "as fresh relay (f2)" "$(printf '%s' "$relay" | cut -c1-72)"
      hosts="$(curl -sL --max-time 25 -A "$UA" "${H[@]}" "$relay" | sed 's#\\/#/#g')" 
      n="$(printf '%s' "$hosts" | grep -oE 'https://[a-z0-9.-]+' | sort -u | wc -l | tr -d ' ')"
      if [ "$n" -ge 1 ]; then
        ok "as relay -> host pages" "$n host(s): $(printf '%s' "$hosts" | grep -oE 'https://[a-z0-9.-]+' | sort -u | tr '\n' ' ')"
      else
        bad "as relay -> host pages" "$(printf '%s' "$hosts" | head -c 120)"
      fi
    else
      bad "as fresh relay (f2)" "no f2 relay in the response"
    fi
  else
    bad "as latest ids" "could not read anime/episode ids from the listing"
  fi

  # auth wall: the same request without the client headers must be refused
  got="$(code "https://anslayer.com/anime/public/configs/get-android-config")"
  [ "$got" = "403" ] && ok "as rejects requests without client headers" "HTTP 403" || bad "as rejects requests without client headers" "HTTP $got (want 403)"
fi

# ---------------------------------------------------------------- legacy catalogues (metadata only)
if run legacy; then
  echo "legacy  upstream catalogues (metadata/fallback)"
  reachable "legacy otakudesu"   "https://otakudesu.blog/ongoing-anime/"
  reachable "legacy kuramanime"  "https://kuramanime.ing/"
  reachable "legacy animekompi"  "https://animekompi.sbs/"
  reachable "legacy rajadonghua" "https://rajadonghua.com/"
fi

# ---------------------------------------------------------------- manga (upstream, kept as fallbacks)
if run manga; then
  echo "manga  upstream manga sources"
  reachable "manga shinigami"  "https://api.shinigami.io/"
  reachable "manga komiku"     "https://api.komiku.org/"
  reachable "manga mangapark"  "https://mangapark.cc/"
  reachable "manga rawkuma"    "https://rawkuma.net/"
  reachable "manga webtoon"    "https://www.webtoons.com/en/"
fi

echo
printf 'passed %d, failed %d\n' "$pass" "$fail"
[ "$fail" -eq 0 ] || exit 1
