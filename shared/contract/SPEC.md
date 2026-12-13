# Tara Browser Cross-Platform Sync Contract

**Contract-Version: 1**

This document plus the golden JSON fixtures under `shared/contract/fixtures/`
(`crypto/`, `wire/`, `auth/`, `bookmarks/`) are the canonical, platform-neutral contract for
Tara Browser's Firefox Sync interoperability: the desktop `spaces` collection wire
format (the collection Zen Browser writes), its PICL cryptography, Hawk request
signing, and the Sync storage API subset both apps use. `ios/` and `android/`
inherit this contract. Both implementations MUST satisfy every fixture.

The key words MUST, MUST NOT, REQUIRED, SHALL, SHALL NOT, SHOULD, SHOULD NOT,
RECOMMENDED, MAY, and OPTIONAL in this document are to be interpreted as described in
RFC 2119.

**Ownership and inheritance.** The contract is owned by the repository, not by a
platform. Proposals change this file and the fixtures first, then the platform
implementations. Platform folders MUST NOT carry forked copies of these rules. `shared/`
is specification and fixtures only: never executable code, platform sources, or
generated files.

**Fixture format.** Every fixture is one JSON file and has a top-level
`"contract": 1` and an `"id"` equal to its basename without `.json`. Single-case
fixtures use:

```json
{ "contract": 1, "id": "<basename>", "purpose": "…", "input": { … }, "expect": { … } }
```

Multi-case fixtures use:

```json
{ "contract": 1, "id": "<basename>", "cases": [ { "id": "…", "input": { … }, "expect": { … } } ] }
```

`input` is always the literal wire/API input, never a platform-internal model.
`expect` uses canonical field names only (wire names plus the derived predicates
defined here, e.g. `isNormalTab`, `decodesAs`). Fixtures are known-answer vectors:
an implementation conforms only if it reproduces `expect` exactly.

---

## 1. Scope and terminology

Scope: reading and writing Zen's `spaces` Sync collection, the `prefs` record that
carries `zen.spaces-sync.normal-tabs`, the `meta/global` write gate (§7.5), the
`crypto/keys` collection-key bootstrap, the
PICL/FxA key derivations behind them, Hawk authentication for Sync storage requests,
BSO id/URL encoding, and reading and writing the Firefox Sync `bookmarks` collection
behind the Zen bookmark source (§7.6).

Not in scope (see §8): the local snapshot cache file format, UI strings, demo content,
favicon handling, threading and log wording.

Terminology:

- **Record (WBO/BSO):** one server-side storage object with an `id` and a `payload`
  (the encrypted envelope string).
- **Cleartext:** the decrypted JSON value of a record, `{id, kind, data}` or a
  tombstone `{id, deleted:true}`.
- **Envelope:** the `{ciphertext, IV, hmac}` JSON object stored inside `payload`.
- **kB:** the 32-byte Firefox Sync master key.
- **Space / tab / folder / split:** the record kinds defined in §3.
- **Dot:** one gradient color definition inside a space theme; the canonical decoded
  form of a theme color.
- **Essentials:** the layout's per-container-bucket essential-tab lists.
- **Normal (unpinned) tab:** a tab whose wire `pinned` flag is `false`; it is synced
  only when `zen.spaces-sync.normal-tabs` is on.

---

## 2. Record envelope and dropping rules

Every decrypted `spaces` record is a JSON object:

| field     | required | type    | notes                                                        |
|-----------|----------|---------|--------------------------------------------------------------|
| `id`      | yes      | string  | Equals the BSO id.                                           |
| `kind`    | yes      | string  | One of `container`, `space`, `tab`, `folder`, `split`, `layout`. |
| `data`    | yes      | object  | Kind-specific payload (§3).                                  |
| `deleted` | no       | boolean | Tombstone marker. MUST be a JSON boolean when present.       |

Dropping rules — a record MUST be ignored (never applied, never surfaced) when any of
these holds:

1. `deleted` is the JSON boolean `true` (tombstone). The string `"true"` is **not** a
   tombstone (`wire-deleted-string`).
2. `kind` is missing, not a string, or not one of the six known kinds
   (`wire-ignored-records`: `future-kind`, `record-missing-kind`).
3. `kind` is `container`. Container records are recognized but contractually never
   applied (`wire-ignored-records`: `container-kind`).
4. `data` is missing or not a JSON object.
5. The kind's required fields are missing or of the wrong type
   (`wire-ignored-records`: `tab-missing-required-fields`; `wire-space-numeric-uuid`).
6. The record fails to parse for any other reason (hostile input is dropped, never
   guessed).

Optional fields of the wrong type decode to `nil`/absent unless a rule below says
otherwise; one bad optional field MUST NOT drop the record.

**Tombstones uploaded.** A delete is uploaded as an encrypted cleartext
`{"id": <id>, "deleted": true}` through the normal PUT path (§7). A raw WBO-level
`deleted` with no ciphertext is not a substitute: the desktop reads `deleted` from the
decrypted cleartext.

---

## 3. Per-kind schemas

### 3.1 Common decoding semantics

- **Strings:** a required string field MUST be a JSON string with the stated
  non-empty constraint. Numbers and booleans are not coerced (`wire-space-numeric-uuid`).
- **Optional strings:** a present non-string value (or `null`) decodes to absent.
- **String arrays:** entries that are not strings are dropped, not fatal
  (`wire-layout-basic`).
- **Boolean flag tolerance:** flag fields (`essential`, `pinned`) accept a JSON
  boolean, or the strings `"true"`, `"false"`, `"1"`, `"0"`. Numeric `1`/`0` is the
  tested form for the prefs bool (§7) and implementations SHOULD accept it for record
  flags too. Any other value (e.g. `"perhaps"`) decodes to absent — there is no
  truthiness coercion (`wire-tab-pinned-string-false`, `wire-prefs-normal-tabs`).
  Plain JSON booleans are the only contractual form for `hasStaticIcon` and
  `defaultContainer`.
- **Unknown fields** MUST be ignored, including unknown members inside a folder's
  `live` object (§3.5.1, `wire-folder-live-object`).

### 3.2 Theme (`space.data.theme`)

| field            | required | notes                                                            |
|------------------|----------|------------------------------------------------------------------|
| `type`           | no       | string, e.g. `gradient`, `solid`.                                |
| `gradientColors` | no       | array of color forms (below).                                    |
| `opacity`        | no       | JSON number.                                                     |
| `texture`        | no       | JSON number.                                                     |
| `lightness`      | no       | JSON number.                                                     |

Color forms inside `gradientColors`:

1. **Hex string:** `"#rgb"`, `"#rrggbb"`, or `"#rrggbbaa"`.
2. **RGB array:** `[r, g, b]` byte values 0–255 (`wire-space-rgb-dots`).
3. **Dot object:** `wire-space-object-dots`:

   | field       | required | notes                                                          |
   |-------------|----------|----------------------------------------------------------------|
   | `c`         | no       | hex string, `rgb(...)` string, or `[r,g,b]` byte array.        |
   | `isCustom`  | no       | JSON boolean, default `false`.                                 |
   | `isPrimary` | no       | JSON boolean, default `false`.                                 |
   | `algorithm` | no       | string.                                                        |
   | `lightness` | no       | JSON number or numeric string (`"60"` → `60`).                 |
   | `position`  | no       | object `{x, y}` of JSON numbers.                               |
   | `type`      | no       | string.                                                        |

Canonical decoded form: `gradientColors` is the list of dot hex colors (`#rrggbb`,
lowercase), absent/empty when there are no decodable dots; each dot exposes `hex`,
`isCustom`, `isPrimary`, `algorithm`, `lightness`, `positionX`, `positionY`, `type`.
Hex conversion rounds `channel * 255` and clamps channels to 0…1.

An unrecognized `c` inside a dot object falls back to gray (`#808080`) on iOS and
drops the theme on Android; see §9.

### 3.3 `space` (`wire-space-basic`, `wire-space-object-dots`, …)

| field           | required | notes                                                       |
|-----------------|----------|-------------------------------------------------------------|
| `uuid`          | yes      | non-empty JSON string.                                      |
| `name`          | no       | string.                                                     |
| `icon`          | no       | string.                                                     |
| `theme`         | no       | §3.2.                                                       |
| `containerGuid` | no       | string; `null`/absent means the default container.          |
| `children`      | no       | string array in sidebar order; non-strings dropped.        |

### 3.4 `tab` (`wire-tab-*`)

| field            | required | notes                                                          |
|------------------|----------|----------------------------------------------------------------|
| `tabId`          | yes      | non-empty JSON string.                                         |
| `url`            | yes      | non-empty JSON string.                                         |
| `title`          | no       | string.                                                        |
| `icon`           | no       | string.                                                        |
| `containerGuid`  | no       | string.                                                        |
| `essential`      | no       | boolean flag.                                                  |
| `pinned`         | no       | boolean flag. **Absent/`null`/`true` = pinned; `false` = normal.** |
| `workspaceUuid`  | no       | string; the owning space uuid.                                 |
| `folderId`       | no       | string; the owning folder, `null`/absent = space root.         |
| `staticLabel`    | no       | string.                                                        |
| `hasStaticIcon`  | no       | JSON boolean.                                                  |
| `defaultContainer` | no     | JSON boolean.                                                  |

Derived: `isNormalTab == (pinned == false)`. Never infer pinning from `children`
membership — the wire flag is the source of truth. Normal tabs are gated by the
`zen.spaces-sync.normal-tabs` pref (§7).

### 3.5 `folder` (`wire-folder-basic`, `wire-folder-live-object`, `wire-folder-live-github`, `wire-folder-live-shapes`, `wire-folder-missing-folderid`)

| field            | required | notes                                  |
|------------------|----------|----------------------------------------|
| `folderId`       | yes      | non-empty JSON string.                 |
| `name`           | no       | string.                                |
| `icon`           | no       | string.                                |
| `workspaceUuid`  | no       | string; the owning space uuid.         |
| `parentFolderId` | no       | string; nested folder parent.          |
| `live`           | no       | object; live-folder metadata, §3.5.1.  |
| `children`       | no       | string array.                          |

**Hostile case.** A folder-kind record without `folderId`
(`wire-folder-missing-folderid`) is still folder-shaped for matching purposes
(`decodesAsFolder: true`) but MUST NOT match any target-folder request — neither a
nil target nor a named one.

**Target-folder matching (D2).** When adding a tab to a requested
`(spaceId, folderId)`:

1. A folder target requires the requested `folderId` to be non-null and non-empty.
   A nil target never matches a folder.
2. The candidate record MUST have `kind == "folder"` and `data.folderId` as a
   non-empty JSON string exactly equal to the requested id.
3. A candidate whose `folderId` is missing, `null`, empty, or non-string never
   matches — neither for a nil target nor for a named one.
4. The matched folder's `workspaceUuid` MUST equal `spaceId`; otherwise fall back to
   the space root so a tab never lands in an unrelated folder.

### 3.5.1 `live` folder metadata (`wire-folder-live-object`, `wire-folder-live-github`, `wire-folder-live-shapes`)

A folder record MAY carry a `live` object. Its presence marks the folder as a live
folder. Zen generates a live folder's items on the device that owns it and syncs only
the provider configuration, never the items themselves.

| field        | required | notes                                                        |
|--------------|----------|--------------------------------------------------------------|
| `type`       | no       | non-empty string provider id, e.g. `rss`, `github`.           |
| `state`      | no       | JSON object; provider configuration.                          |
| `state.url`  | no       | string; the provider's source URL.                            |

Canonical decoded form:

- `isLiveFolder` — `true` exactly when `data.live` is a JSON object; `null`, a
  string, an array or a number decode as "not a live folder"
  (`wire-folder-live-shapes`).
- `liveType` — the trimmed non-empty `type` string, otherwise absent. Unknown
  provider ids are kept unchanged.
- `liveSourceURL` — `state.url` when it is an absolute `http` or `https` URL with a
  host; otherwise absent. `http` sources are valid (Zen's own fetcher accepts
  them). Values such as `javascript:…`, relative paths or non-strings never decode
  to a source.

`live` never changes where the folder sits or how it looks in the list: it stays an
ordinary folder record (name, icon, children). The metadata only describes how Zen
generates the folder's items, so a client MAY use it for a provider label or a link
to the source inside the expanded folder. It MUST NOT invent items from it.

Unknown members inside `live` and `state` MUST be ignored; they are provider state
this contract does not model (for example `maxItems`, `timeRange`, `repos`).

**Items are not part of the contract.** Zen excludes the tabs a live folder
generates from `tab` records and from the folder's `children`, so a client MUST
NOT expect them. A reader MUST NOT synthesize or upload them, and MUST NOT read an
empty `children` list as a deleted or broken folder. Writes MUST preserve `live`
unchanged (§7.5.5).

### 3.6 `split` (`wire-split-basic`, `wire-split-normal-pinned-false`)

| field           | required | notes                                                         |
|-----------------|----------|---------------------------------------------------------------|
| `splitId`       | yes      | non-empty JSON string.                                        |
| `gridType`      | no       | string, e.g. `vsep`, `grid`.                                  |
| `pinned`        | no       | boolean flag; absent/`null`/`true` = pinned, `false` = normal. |
| `tabs`          | no       | string array of member tab ids, order preserved.              |
| `workspaceUuid` | no       | string.                                                       |
| `folderId`      | no       | string.                                                       |

Derived: `isNormalSplit == (pinned == false)`. Split member tabs MUST NOT resurface as
individual unplaced tabs; the group occupies the slot.

### 3.7 `layout` (`wire-layout-basic`)

| field        | required | notes                                                             |
|--------------|----------|-------------------------------------------------------------------|
| `spaces`     | no       | string array; space display order. Non-strings dropped.            |
| `essentials` | no       | object mapping container bucket → string array. Non-strings dropped. |

A malformed (non-array) bucket MUST be dropped without discarding valid buckets (§9
records the current platform divergence). Missing or empty `essentials` is
equivalent to none.

### 3.8 `container`

Recognized for forward compatibility, never applied. Any record with
`kind == "container"` is dropped.

---

## 4. Cryptography (PICL / FxA / oldsync)

Primitives: HMAC-SHA256, SHA-256, and HKDF-SHA256 as specified by RFC 5869.

**HKDF salt.** All derivations use an empty salt. Implementations MUST treat an
empty/absent salt as `HashLen` (32) zero bytes, exactly as RFC 5869 §2.2 prescribes;
this is byte-identical to CryptoKit's `HKDF(salt: Data())` and Android's 32-byte
default (`crypto-hkdf-rfc5869-case1`, `crypto-sync-key-bundle-kb-zero`).

**Namespace.** `identity.mozilla.com/picl/v1/`; the HKDF `info` is
`namespace + name`, UTF-8 (`identity.mozilla.com/picl/v1/<name>`).

**Sync key bundle (`syncKeyBundle`).** From `kB`:

- `info = "identity.mozilla.com/picl/v1/oldsync"`, length 64.
- `encryptionKey = material[0..32]`, `hmacKey = material[32..64]`.
- Fixture: `crypto-sync-key-bundle-kb-zero`.

**Token material (`tokenMaterial`).** From a token and a type (e.g.
`sessionToken`, `keyFetchToken`):

- `info = "identity.mozilla.com/picl/v1/<type>"`, length 96.
- `id = hex(material[0..32])` → Hawk id; `authKey = material[32..64]` → Hawk key;
  `bundleKey = material[64..96]` → OAuth token bundling.
- Fixture: `crypto-token-material-session-token`.

**Client state (`clientStateBytes`).** `SHA-256(kB)[0..16]`, rendered for the token
server as unpadded base64url. Fixture: `crypto-client-state-bytes-kb-zero`.

**Unbundle.** For `payload = ciphertext || tag` (32-byte trailing tag), namespace
`name`, bundle key `bundleKey`:

- `material = HKDF(bundleKey, namespace + name, 32 + len(ciphertext))`.
- `hmacKey = material[0..32]`, `xorKey = material[32..]`.
- Verify `HMAC-SHA256(hmacKey, ciphertext) == tag` (constant-time compare), then
  `plaintext = ciphertext XOR xorKey`.
- Reject `payload` shorter than 32 bytes.
- Fixture: `crypto-unbundle-account-keys`.

**BSO envelope.** The encrypted record payload is a JSON object with exactly these
field names and types:

| field        | type   | notes                                      |
|--------------|--------|--------------------------------------------|
| `ciphertext` | string | standard base64 of the AES-256-CBC output. |
| `IV`         | string | standard base64 of the 16-byte IV. Two capital letters, exactly `IV`. |
| `hmac`       | string | lowercase hex of HMAC-SHA256.              |

Rules:

- The HMAC is computed over the **base64 ciphertext string bytes** (UTF-8), not over
  the raw ciphertext.
- Encryption/decryption is AES-256-CBC with PKCS#7 padding.
- Decryption MUST verify the HMAC before decrypting; a mismatch raises
  `bso hmac mismatch`. Invalid base64 raises `bso base64`. HMAC comparisons are
  constant-time on both platforms.
- Envelope geometry is validated before decryption: an `IV` that does not decode to
  exactly 16 bytes raises `bso iv length`; a `ciphertext` that is empty or not a
  multiple of the 16-byte block size raises `bso ciphertext length`.
- Fixtures: `crypto-bso-envelope-valid`, `crypto-bso-envelope-tampered-hmac`.

Error strings shared by both platforms: `invalid hex`, `xor length mismatch`,
`bundle too short`, `bundle hmac mismatch`, `bso hmac mismatch`, `bso base64`,
`bso iv length`, `bso ciphertext length`.

---

## 5. Hawk authentication

**Normalized preimage.** Exactly ten lines joined with `"\n"` (so the string ends with
the separators for the three trailing empty lines):

1. `hawk.1.header`
2. Unix timestamp (seconds, decimal)
3. nonce
4. HTTP method, uppercased
5. resource — the **verbatim** request-line path and query, percent-encoding preserved
6. host, lowercased
7. port (decimal; default 443 for https, 80 for http)
8. payload hash, or the empty string when there is none
9. `ext` — always empty
10. always empty (trailing line)

Example for `hawk-authorization-resource`:

```
hawk.1.header
1700000000
nonce
PUT
/1.5/1/storage/spaces/%7Babc%7D
sync.example.com
443


```

**MAC.** `base64(HMAC-SHA256(key, UTF-8(normalized)))`.

**Authorization header.**
`Hawk id="…", ts="…", nonce="…", mac="…"`, in that order. Append `, hash="…"` only
when a payload hash is present. Fixture: `hawk-authorization-resource`.

**Payload hash.**
`base64(SHA-256("hawk.1.payload\n" + normalizedContentType + "\n" + body + "\n"))`,
where `normalizedContentType` is the content type truncated at the first `;` and
trimmed. Fixture: `hawk-payload-hash`.

**Nonce.** 8 random bytes, base64, with `+`, `/`, and `=` removed. Tests use a fixed
nonce; determinism is required only for vectors, never at runtime.

**Verbatim resource rule.** Signing MUST use the exact percent-encoded resource from
the request line. Do not derive it from a URL parser that decodes escapes — on iOS
`URL.path` turns `%7B` back into `{` and breaks the MAC. Call sites pass `resource`
explicitly; see §9 for the platform difference.

---

## 6. BSO ids and URLs

The record id is an opaque server-side string. For the request line it MUST be
percent-encoded over its UTF-8 bytes with exactly the RFC 3986 unreserved set
`A–Z a–z 0–9 - . _ ~`; every other byte becomes `%XX` with **uppercase** hex digits.
Plain ids pass through unchanged. Fixture: `bso-ids-percent-encoding`.

Examples: `{ebaf893e-6ab2-4dbe-a336-62beb0c2b962}` →
`%7Bebaf893e-6ab2-4dbe-a336-62beb0c2b962%7D`; `layout` → `layout`;
`1787333003647-5` → `1787333003647-5`.

Storage URLs use `/storage/<collection>/<encodedBSOId>` for PUT and
`/storage/<collection>?…` for GET.

---

## 7. Sync API usage

**Collections.** Spaces live in `spaces`. The single `prefs` record carries the synced
preferences as `{"value": {…}}`:

- `zen.spaces-sync.normal-tabs` (bool): the normal-tabs opt-in. When the record is
  absent or unreadable, callers default to `true`.
- `zen.workspaces.separate-essentials` (bool, optional): Zen 1.23 and later register
  this pref for sync. Firefox's prefs engine writes `null` for a pref the user never
  changed, so the key is present with a `null` value until the default is touched.
  See §7.4.

Collection keys are read from `crypto/keys`.

**Normal-tabs capability (write gating).** The read default above applies to display
filtering only. Write flows that can author a `pinned:false` tab MUST use the derived
`normalTabsCapability` predicate (`wire-prefs-normal-tabs-capability`), which
distinguishes "the browser supports normal-tab syncing" from "the option is on":

| value      | condition                                                                 | meaning                                                            |
|------------|---------------------------------------------------------------------------|--------------------------------------------------------------------|
| `enabled`  | prefs record present, key present, value parses true (§3.1 bool tolerance) | version supports it and the user turned it on                       |
| `disabled` | prefs record present, key present, value parses false/`null`/unparseable   | version supports it (Zen registers the pref for sync only in versions that sync normal tabs), but the option is off |
| `absent`   | no readable prefs record, or key missing                                   | support is not proven (older Zen, or prefs sync unavailable)        |

A client that would write a `pinned:false` tab while the capability is not `enabled`
MUST fall back to a pinned record: normal records are held back, not tombstoned, while
the option is off (see "Normal-tabs gating" below), so the tab would otherwise be
invisible on every device. A `pinned:false` tab or split record observed in `spaces`
proves browser support (records linger after the option is turned off), so
implementations SHOULD report `disabled` rather than `absent` in that case.

**Full read.** `GET /storage/spaces?full=1&limit=2500`, following the
`X-Weave-Next-Offset` response header for subsequent pages
(`&offset=<encoded>`, same unreserved encoding), up to **50 pages**. Pagination stops
when the server signals no next offset, the page is empty, or the next offset equals
the previous one (stuck-token guard).

**Write.** `PUT /storage/spaces/<encodedBSOId>` with body
`{"payload": "<envelope JSON string>"}` where the payload is the §4 envelope string
for the encrypted cleartext record. Deletes PUT a tombstone cleartext (§2).

**Collection keys bootstrap.** `GET /storage/crypto/keys`. If it has no `payload`,
create it with `PUT /storage/crypto/keys` carrying an envelope for
`{"default": [<encB64>, <hmacB64>], "collections": {…}}` with fresh random 32-byte
keys, then re-read. Otherwise decrypt the payload with the sync key bundle (§4) and
index per-collection key bundles, falling back to `default`.

**Token server.** `GET https://token.services.mozilla.com/1.0/sync/1.5` with:

- `Authorization: BrowserID <assertion>`.
- `X-KeyID: <keysChangedAt>-<unpadded base64url(clientStateBytes(kB))>` (the legacy
  oldsync scope uses `keysChangedAt` verbatim, normally `0`).

The response provides `uid`, `api_endpoint`, `id`, `key`, and `duration`; `id`/`key`
are the Hawk credentials used for all Sync storage requests.

**Endpoint validation.** Clients MUST reject a non-HTTPS token-server `api_endpoint`
with the error string `insecure sync endpoint` before signing or sending any request.
Redirects MUST NOT be followed for Sync storage or auth-server requests.

**Normal-tabs gating.** Records with `isNormalTab`/`isNormalSplit` are hidden when the
pref is off, but are not tombstoned; they reappear when the option returns.

### 7.1 FxA auth error-body mapping (`auth-errno-103`)

FxA endpoints that return HTTP >= 400 with a JSON error body map to error kinds:

- `errno` `103` (two-step authentication enabled) MUST map to the **totpRequired**
  error kind so callers can prompt for a TOTP code instead of treating it as a
  generic sign-in failure.
- Any other `errno` MUST map to the plain **auth** error kind, carrying the body's
  `message` (falling back to `error`, then to `HTTP <status>`).
- Statuses below 400 MUST NOT map to an error.

**Dead sessions.** HTTP `401` with `errno` `110` (invalid authentication token) on a
request signed with the stored session token is the only proof that the session is
dead. It stays an **auth** error, marked session-invalid, and that mark MUST survive
the fallback from OAuth to BrowserID credentials. Clients MUST then sign out and
explain why on the sign-in screen.

Nothing else may sign the user out automatically. That includes `errno` `109` and
`111`, token-server rejections, and storage `401`s: a storage `401` is retried once
with fresh credentials obtained through the session, so one that persists proves the
session is alive. A rejection MUST be ignored when the user signed out or switched
accounts after the request started.

### 7.2 Conditional writes and conflict handling

Writes MAY carry a condition on the target resource's server-side timestamp via the
`X-If-Unmodified-Since` request header. The header value is a decimal server
timestamp string in the same format as `X-Last-Modified` (e.g. `"1700000000.00"`).

- **Semantics.** The server compares the header value with the target's current
  timestamp. If they differ, the write is rejected with **412 Precondition Failed**,
  an **empty body**, and an `X-Last-Modified` response header carrying the target's
  current timestamp. On success the response `X-Last-Modified` carries the new
  timestamp.
- **Resource granularity.** The condition applies to the timestamp of the addressed
  resource. A BSO URL (`/storage/<collection>/<encodedBSOId>`) conditions on that
  BSO's timestamp; a collection URL (`POST /storage/<collection>`) conditions on the
  collection's timestamp.
- **Missing timestamp = 0 (create-if-absent).** A BSO with no server timestamp is
  treated as timestamp `0`, so `X-If-Unmodified-Since: "0"` creates the record
  only if it does not already exist; if it exists, the server responds 412.
- **Multi-record POST.** `POST /storage/<collection>` with
  `X-If-Unmodified-Since` conditions the whole request on the collection timestamp.
  There is no per-BSO condition inside the POST body: every record in one POST
  shares the single collection-level condition. The condition is all-or-nothing (a
  412 writes no record), but the records are not: the server validates and stores
  each one separately, so a 200 can apply some records and reject others. The
  response body reports the per-record outcome:
  `{"modified": <timestamp>, "success": [<id>, …], "failed": {<id>: <reason>, …}}`.
  A requested id that is in `failed` or missing from `success` was not written.
- **Expected client behavior.** On 412 the client SHOULD re-read the target (GET for
  a collection, GET/HEAD for a BSO), merge the server state, retry the write
  **once** with the fresh `X-Last-Modified` value as the new condition, and surface
  a conflict to the caller if the retry also fails. The retry MUST NOT loop. A
  partial POST outcome is handled the same way: re-read, recompute the same
  semantic edit against the fresh state, and retry once. Edits MUST be idempotent
  for this to be safe (reuse the same new record id, union rather than append).
  A retry that finds its edit already half-applied (some records stored, others
  rejected) MUST complete the missing records instead of treating the fresh
  state as a no-op.
- **Collection without a timestamp.** When the read that plans a conditional POST
  returns no `X-Last-Modified` (for example a 404 on a collection that does not
  exist yet), the client MUST send `X-If-Unmodified-Since: "0"` rather than drop
  the condition.
- **Legacy unconditional writes.** Omitting the header performs an unconditional
  write, exactly as before this section. Servers MUST continue to accept it and
  clients MUST NOT require conditional support; conditional writes are an additive,
  non-breaking optimization.

### 7.3 Recorded HTTP exchanges

`shared/contract/http/` holds recorded request/response exchanges for the Sync
storage subset in §7. They are flat, one JSON file per recording, versioned with the
same top-level `"contract": 1`, and use:

```json
{
  "contract": 1,
  "id": "<basename without .json>",
  "purpose": "…",
  "input": { "request": { "method": "GET", "path": "/storage/spaces", "headers": { … } } },
  "expect": { "response": { "status": 200, "headers": { … }, "body": null } }
}
```

- `id` MUST equal the file's basename without `.json`.
- `input.request.path` is the request-line path after the token server's
  `api_endpoint`, verbatim percent-encoded, including the query string when present.
- `input.request.headers` records only the semantically relevant request headers
  (e.g. `X-If-Unmodified-Since`). Method and path are always present. Hawk
  `Authorization` headers are never recorded because their timestamp, nonce, and MAC
  are request-specific or random; §5 covers Hawk.
- `expect.response.body` is `null` when the response has no body **or** when the body
  contains record/crypto material (BSO lists, envelopes) that the test constructs
  itself; it is a JSON object when the body is plain JSON. Ciphertext MUST NOT be
  embedded in recordings. Structural predicates may accompany `body: null`: the
  `crypto/keys` recordings use `"hasPayload": true` and
  `"collections": ["default"]` to describe an envelope the test builds.
- Recordings are documentation and hermetic test vectors for behavior already
  specified in §7; they are **not** a new wire-format requirement and add no fields
  to the protocol.
- **Systems without conditional-header support.** A system that strips
  `X-If-Unmodified-Since` performs the write unconditionally, which remains
  contract-conformant for the write itself; the client detects the lost condition by
  re-reading and comparing timestamps. A system that rejects the conditional header
  with an HTTP error (e.g. **400**) surfaces that error to the caller: the client does
  not automatically retry the write unconditionally and does not loop on the
  conditional form against that server. Callers MAY instead fall back to unconditional
  writes through the local safe-sync switch (§8), which re-reads to detect conflicts;
  that switch is a non-contractual implementation detail.

### 7.4 Essentials grouping

The layout record always groups essentials by container bucket (§3.7), but Zen
Desktop renders them container-specific or shared depending on the
`zen.workspaces.separate-essentials` pref. Both platforms MUST resolve the same
effective grouping automatically, with no user-facing override:

1. When the `prefs` record carries `zen.workspaces.separate-essentials`, that value
   is decisive. Zen 1.23 and later register the pref for sync; Firefox's prefs
   engine writes `null` for a pref the user never changed while keeping the key.
   Zen's default is `true`, so a present key whose value is `null` or unparseable
   means container-specific (§3.1 bool tolerance; fixture
   `wire-prefs-separate-essentials`).
2. Otherwise the browser does not sync the pref (Zen 1.22 and older, or an
   unreadable `prefs` record): infer container-specific iff at least one essential
   sits in a bucket other than `default`.

Rendering follows desktop `_shouldShowTab`: a space with a container shows its
bucket; a space without one shows the `default` bucket plus buckets no space uses
(orphan containers). Shared grouping shows every essential on every space, merging
buckets `default` first, the rest in stable key order (the wire format orders tabs
within a bucket only). When several buckets are merged, entries MUST additionally be
de-duplicated by URL across buckets, first occurrence winning, because the same site
is commonly stored once per container bucket; a genuine duplicate within a single
bucket is preserved.


### 7.5 Write preconditions

These rules apply to every write to `spaces`, in both the conditional and the legacy
path. A client that cannot meet one MUST refuse the whole write and change nothing.

1. **Engine version gate (`wire-meta-global-write-gate`).** Before writing, read
   `GET /storage/meta/global`. Its `payload` is a plain JSON string, not an envelope.
   Writes are allowed when the record is absent or has no payload. Otherwise the
   payload MUST parse as a JSON object; when it has `storageVersion`, that MUST be the
   number `5`; when it has an `engines` member, that MUST be an object; when
   `engines` has a `spaces` member, it MUST be an object whose `version` is a JSON
   number no greater than `3`, the Zen Spaces engine version this contract
   describes. Anything else blocks writes.
2. **Complete read.** The read that plans a write MUST be complete: every page parsed
   as a JSON array and pagination ended because the server signalled no next offset,
   not because a page cap was hit. A malformed page is an error for reads too; it is
   never treated as an empty page.
3. **Present parent.** The space (or folder) that a new tab attaches to MUST come
   from that read. A client MUST NOT build a parent record from a local cache or any
   other source. If the target space's record is absent or deleted, the write fails
   as "target missing". If it is present but does not decrypt, the write fails as an
   incomplete read.
4. **Removals see everything.** A delete, move or pin rewrites every parent that
   references the id, so it MUST refuse when any record in the planning read fails
   to decrypt.
5. **Preserve what you don't own.** A rewritten record starts from its decrypted
   cleartext. Only the edited `data` fields change; unknown top-level fields and
   unknown `data` fields (for example a folder's `live` object) are written back
   unchanged. When an edited list such as `children` holds non-string entries, the
   string entries are kept in order and the rest are dropped, matching the read rule
   in §3.1.
6. **Key records.** Each `crypto/keys` bundle MUST be an array of at least two
   base64 strings that decode to 32 bytes each; anything else is a crypto error, not
   a crash.

### 7.6 Bookmarks collection

The Firefox Sync `bookmarks` collection is a second synced collection with its own
engine and its own schema. It backs the Zen bookmark source. Its records are
cleartext JSON like every other record (§2), but they do not use the `kind`/`data`
shape of §3: Firefox's flat bookmark fields sit directly on the record. The
fixtures under `shared/contract/fixtures/bookmarks/` are cleartext; the test encrypts
them like any other record.

**Decoding one record.** The checks apply in this order:

1. `deleted` is the JSON boolean `true` → **tombstone**. It is recognized so a delete
   is not mistaken for corruption, but it is ignored: never shown, never applied
   (`bookmarks-decode-table`: `tombstone`). Only that exact boolean makes a tombstone:
   `1`, `"true"`, `"1"`, `false` and every other value do not, and the record decodes
   normally by the rules below (`deleted-number`, `deleted-string`).
2. `id` MUST be a non-empty string, otherwise the record is dropped (`missing-id`).
3. `parentid` MUST be a non-empty string. The one exception is the root `places`,
   which has no parent (`missing-parentid`, `places-without-parentid`).
4. `type` decides the node:
   - `bookmark`: `bmkUri` MUST be a non-empty string; otherwise dropped
     (`bookmark-missing-bmkUri`; an empty string counts as missing,
     `bookmark-empty-bmkUri`).
   - `folder`: `children` is an array of ids; a missing `children` decodes to `[]`
     (`folder-no-children`).
   - `separator`: kept as a separator node with no url and no children.
   - `query`, `livemark`, `microsummary`, or any other value: dropped, never guessed
     at (`query`, `livemark`, `unknown-type`).
5. `title` is optional per §3.1: it defaults to `""` and a non-string decodes as
   absent.
6. `dateAdded` is optional and decodes identically on every platform. Only a JSON
   number that is finite and inside the signed 64-bit range (`-2^63` … `2^63-1`)
   decodes; its value is truncated toward zero to whole milliseconds
   (`1700000000123.9` → `1700000000123`, `-1700000000123.9` → `-1700000000123`).
   Everything else decodes as absent, exactly like a missing field: a non-number (a
   string such as `"1700000000123"`, `null`, or a JSON boolean — a boolean is not a
   number even where the platform represents both with one type), NaN or ±infinity
   (not valid JSON, but a parser may expose them), and any value outside the signed
   64-bit range (`1e20`). Absence never drops the
   record and is never an error; ordering treats it as `0` (Tree rule 1). Decoding
   MUST NOT trap, clamp or saturate. Truncation affects only the decoded value used
   for display and ordering: the raw wire value stays part of the record and is
   written back unchanged (rule 7; `bookmarks-decode-table`: `dateAdded-fractional`,
   `dateAdded-negative`, `dateAdded-out-of-range`, `dateAdded-string`,
   `dateAdded-boolean`).
7. Every other field (`tags`, `keyword`, `loadInSidebar`, `parentName`, `charset`, …)
   is preserved verbatim. Those fields are part of the record and MUST be written
   back unchanged, exactly as §7.5 rule 5 requires for `spaces`.

**Roots.** Root ids, display titles and positions are contract, not data. A synced
root `title` is ignored, and a root is never renamed, moved or deleted:

| id        | display title      | visible |
|-----------|--------------------|---------|
| `places`  | —                  | no      |
| `toolbar` | Bookmarks Toolbar  | yes     |
| `menu`    | Bookmarks Menu     | yes     |
| `mobile`  | Mobile Bookmarks   | yes     |
| `unfiled` | Other Bookmarks    | yes     |

**Reserved ids.** `places`, `toolbar`, `menu`, `mobile` and `unfiled` are reserved.
A reserved id is a root, never a child: a folder's `children` array that names one,
and a kept record whose `parentid` is a folder and whose id is reserved, are both
ignored as child edges (`bookmarks-tree`: `reserved-child-ids`). The reserved roots
appear only at the top level of the tree, in the fixed order below, and a record with
a reserved id never renders inside another folder even when its `parentid` names one.

**Tree.** The visible tree is built from the kept records:

1. A folder's children start with the ids in its `children` array, in that order,
   skipping reserved ids and ids with no kept record (`bookmarks-tree`: `ghost`,
   `reserved-child-ids`). Kept records whose `parentid` is that folder but which are
   absent from `children` are appended after them, ordered by `dateAdded` ascending,
   then `id` ascending; an absent `dateAdded` sorts as `0`. Reserved ids are skipped
   on these unlisted edges too.
2. A kept record whose `parentid` does not resolve to a kept folder is an **orphan**.
   Orphans are appended to the end of `unfiled`, after all its other children, in the
   same `dateAdded`/`id` order. An appended orphan is display-only: it has no child
   edge a move may rewrite, so a move that names it as its `placement` sibling is
   refused (rule 10).
3. When the collection holds no kept `unfiled` folder but has orphans, the tree gets a
   synthetic `unfiled` root: id `unfiled`, display title "Other Bookmarks", holding the
   orphans in rule 2's order (`bookmarks-tree`: `orphan-synthetic-unfiled`). It is
   display-only and is never written; an add or delete plans against the records that
   were read, so it never appears as a POST target. The node carries a **synthetic
   marker** in both platforms' tree models (`isSynthetic`), survives the local snapshot
   cache, and MUST NOT be offered as a destination for an add or a move: no kept record
   backs it, so the planner can only report `notFound`.
4. Traverse depth-first from each visible root with a visited set: an id is placed at
   most once, and an id that was already visited is skipped even when a folder lists
   it again. This terminates folder cycles; the first encounter wins and the back
   edge is dropped (`bookmarks-tree`).
5. The top level is `toolbar`, `menu`, `mobile`, `unfiled`, in that order. A root with
   no children is hidden; `places` is never shown.

**Writes.** A write requires `engines.bookmarks.version == 2` in the `meta/global`
payload, plus the §7.5 preconditions with this collection in place of `spaces`.
Anything else — meta/global absent, payload unparseable, no `bookmarks` engine, or a
version other than `2` — makes the collection read-only: no request is sent and the
action reports read-only (`bookmarks-write-readonly`). This is deliberately stricter
than §7.5 rule 1, which lets writes proceed when meta/global is absent: a bookmark
write is never sent without a positive version-2 gate. §7.5 rule 4's "rewrite every
parent that references the id" is narrowed here: a delete rewrites only the folder
named by the target's `parentid`, and its failure repair (rule 7) only the folders
this client's own POST already carried.

1. **One conditional POST.** Plan from the conflict-safe collection read (§7.2, §7.5
   rule 2) and send one `POST /storage/bookmarks` with
   `X-If-Unmodified-Since` equal to that read's collection timestamp. The request is
   conditioned as a whole, but its records are applied independently: a 200 can store
   some and reject others (§7.2). A 412 or a partial per-record outcome re-reads,
   recomputes the same edit against the fresh state and retries once with the same new
   id; a second failure is an error. Retry planning uses a **normalized failure map**,
   never the response body verbatim: it holds every id of this client's POST that is
   a key of `failed`, carrying the server's reason, plus every such id that is absent
   from `success`, carrying the synthetic reason `missing`. An id listed in neither
   field was not written (§7.2) and MUST count as failed for both the caller-visible
   outcome and the recovery rules below — a server answering
   `{"success": [<bookmark>], "failed": {}}` still leaves `mobile` unwritten. An
   explicit reason always wins over `missing`.
2. **The planning read is strict.** Every WBO returned by a read that plans a write
   MUST decrypt to a payload, and that payload MUST be a JSON object. A record with
   no payload, one whose payload does not decrypt, or one whose decrypted payload is
   not an object (an array, string, number or `null`) aborts the write: no request is
   sent. A payload that decrypts to the empty object `{}` is a valid object, not
   corruption: the decoder drops it as `missing-id` (Decoding, rule 2) and the write
   proceeds from the other records. Display reads may skip undecryptable records; a
   write may not. The successful response itself MUST be a JSON array of WBO objects: a
   zero-byte body, a body that is not JSON, a body that is not an array, and an array
   holding a non-object element (`[null]`) are all a malformed page and an error — a
   write is never planned from one, even when a next offset is offered. A valid empty
   array `[]` is a complete page: an empty page does not end the collection while the
   response carries a next offset, and pagination continues. HTTP 404 means the
   collection does not exist and reads as a collection with no records, not an error:
   an add then plans against an empty collection and a delete reports `notFound`.
3. **Add.** The new id is 12 characters from the base64url alphabet. The POST carries,
   in this order, the new bookmark and then the rewritten `mobile` folder:
   - bookmark: `{id, type: "bookmark", parentid: "mobile", parentName: "mobile",
     title, bmkUri, dateAdded: <now ms>, tags: []}`.
   - `mobile`: the existing record with the new id appended to the end of its
     `children`; every other field, including unknown ones, is unchanged
     (`bookmarks-write-add`).

   The record with id `mobile` decides the parent. A kept folder under that id is the
   existing record and the id is appended to it. An absent record, or a tombstone, is
   created fresh as `{id: "mobile", type: "folder", parentid: "places",
   parentName: "", title: "mobile", children: [<new id>], dateAdded: <now ms>}`
   (`bookmarks-write-add-no-mobile`). Anything else under that id — a kept bookmark,
   separator or unsupported type, or one dropped for another reason — makes the
   action fail as `mobileOccupied` with no request
   (`bookmarks-write-add-mobile-occupied`). When a kept `bookmark` anywhere in the
   collection already has exactly the same `bmkUri` string, nothing is written and
   the action reports "already saved" (`bookmarks-write-add-duplicate`).
4. **Add recovery.** When the previous POST's normalized failure map contains
   `mobile` and this client's new id is in that POST's `success`, the fresh read
   decides the retry (`bookmarks-write-add-recovery`):
   - the bookmark still has `parentid` `mobile` and `mobile` does not list it:
     - `mobile` is a kept folder → send only that folder record with the id appended
       to `children`; the bookmark record is not re-sent.
     - `mobile` is absent or a tombstone → send only a freshly created `mobile`
       folder in rule 3's shape, listing the id and carrying the action's
       `dateAdded`: `{id: "mobile", type: "folder", parentid: "places",
       parentName: "", title: "mobile", children: [<new id>],
       dateAdded: <action dateAdded>}`. Completing the missing folder is not
       optional: leaving the bookmark parented to a `mobile` that does not exist
       makes it an orphan, not a finished add.
     - any other record under `mobile` (rule 3's `mobileOccupied` test) → report
       `mobileOccupied` and send nothing.
   - `mobile` already lists the id, or the bookmark's `parentid` is no longer
     `mobile` → report `saved` and send nothing.
   - the bookmark is absent → plan the normal two-record POST of rule 3.

   Recovery is evaluated before the duplicate-`bmkUri` no-op, so an add that is half
   applied is completed even though its own bookmark now matches the URI.
5. **Rename.** Re-upload the kept bookmark with only `title` changed; id, parentid,
   bmkUri, dateAdded and every unknown field stay unchanged
   (`bookmarks-write-rename`).
6. **Delete.** Only a kept `bookmark` or `separator` may be deleted — never a folder
   or root. The target id MUST NOT be reserved and the kept record's kind MUST be
   `bookmark` or `separator`; otherwise the action fails as `invalidTarget` with no
   request (`bookmarks-write-delete-reserved`). A delete MAY carry an expected URL
   (`expectedBmkUri` in the action): when the fresh record's `bmkUri` differs from it,
   the action reports `changed` and sends nothing (`bookmarks-write-delete-url-changed`);
   `changed` means the bookmark was **not** removed and a caller MUST NOT report a
   removal for it. An id with no kept record is `notFound` with no request, and that
   covers both an absent id and an id present only as a tombstone: a tombstone is not
   a record to delete, and rule 6 never sends one. The single exception is rule 7,
   which may repair the parent of this client's own accepted tombstone. Otherwise the
   POST carries, in this order, the tombstone and then the rewritten parent folder:
   - tombstone: `{id, deleted: true}`.
   - parent: the kept folder whose id equals the target's `parentid`, with the id
     removed from `children`, and only when that folder's `children` actually lists
     the id; every other field is unchanged. Only that folder is rewritten: a folder
     that also lists the id in its own `children` is not touched
     (`bookmarks-write-delete`, `bookmarks-write-delete-parent-only`). When the
     `parentid` is not a kept folder, or its `children` does not contain the id, no
     parent record is sent and the POST is the tombstone alone
     (`bookmarks-write-delete-parent-unlisted`).
7. **Delete recovery.** When this client's tombstone for the target is in the previous
   POST's `success` but the parent rewrite was not applied — the parent is in that
   POST's normalized failure map — the retry re-reads and never re-sends the tombstone
   (`bookmarks-write-delete-recovery`). The fresh read decides, in this order:
   1. **Restored target.** A kept live record under the id (any kind; a tombstone is
      not one) was re-created after this client's tombstone was accepted. It MUST NOT
      be deleted again, and its parent folders MUST NOT be rewritten either: the
      record keeps its listed position. When the action carries `expectedBmkUri` and
      the live record's `bmkUri` differs, the action reports `changed`; otherwise it
      reports `restored`. Nothing is sent.
   2. **Still deleted.** The target is absent or a tombstone: send only the kept
      folders that still list the id and are named by the previous POST's normalized
      failure map, each rewritten without the id, in ascending id order. The kind
      check of rule 6 does not apply on this path: the target's tombstone state is
      expected. When no such folder needs repair, the action reports `deleted` and
      sends nothing.
   3. **Not ours.** When this client's tombstone was not accepted by a previous POST,
      rule 6 applies unchanged: an absent or tombstoned target is then `notFound`
      with no request, typically discovered after a 412.
8. **Touch nothing else.** No other folder, root or bookmark is modified and no record
   outside the edit is included in the POST.
9. **Add into a folder.** An add MAY name a target folder (`parentid` in the action).
   Absent, or equal to `mobile`, it is rule 3 unchanged. Any other value MUST name a
   kept `folder` that is not `places`; a missing or tombstoned id is `notFound` and any
   other kind, or `places`, is `invalidTarget`, both with no request. The POST then
   carries the new bookmark with `parentid` set to that folder and `parentName` set to
   the folder's **parent name** (below), followed by that folder rewritten with the id
   appended to `children`; every other field is unchanged
   (`bookmarks-write-add-folder`). The duplicate-`bmkUri` no-op of rule 3 applies
   unchanged. Rule 4's recovery applies with the named folder in place of `mobile`:
   the previous POST's requested ids are the new id and that folder, a kept folder
   that does not list the id is sent alone with the id appended, and a folder that is
   no longer a kept folder reports `notFound` with no request (only `mobile` is ever
   created fresh).

   The **parent name** of a folder is its id for a root (`toolbar`, `menu`, `mobile`,
   `unfiled`) and its `title` otherwise.
10. **Move.** A move (`{type: "move", id, parentid, placement?, from?, expectedBmkUri?}`) puts a kept
    record into a kept folder next to the sibling the page showed. The target MUST NOT
    be reserved and MUST be a kept `bookmark`, `separator` or `folder`; the destination
    MUST be a kept `folder` other than `places` and other than the target. Moving a
    folder into itself or into one of its descendants is refused. The descendant edges
    of the fresh read are **both** kinds of child edge the tree shows (§7.6 tree rule
    1): the kept ids a folder's `children` lists **and** the kept records whose
    `parentid` names the folder. A partial move by another client can leave the second
    kind without the first — a folder whose `parentid` names a folder that does not
    list it — and that edge alone makes the destination a descendant, so it refuses
    the move just the same (`bookmarks-write-move/descendant-parentid-only`). Each id
    is visited once.
    A move MAY carry an expected URL (`expectedBmkUri`, as in rule 6): the URL the
    caller matched the record by. When the fresh target's `bmkUri` differs from it —
    another client repointed the record in between — the move reports `changed` and
    sends nothing (`bookmarks-write-move/url-changed`); a matching URL plans the move
    unchanged (`bookmarks-write-move/url-matches`). A caller that moves one source's
    copy so it can drop the other source's copy MUST send it, and MUST keep the
    other copy on `changed`.
    A missing target or destination is `notFound`; every other refusal is
    `invalidTarget`; neither sends a request. Otherwise the POST carries, in this
    order and only when the record changes:
    - the target, rewritten **exactly once**, with `parentid` set to the destination and
      `parentName` set to the destination's parent name (rule 9) when its `parentid`
      differs. When the target is a folder whose own `children` lists its own id, that
      self-edge is removed in the **same** record as the parent change — never a second
      record under the same id, which would overwrite the first one by id. A target
      whose `parentid` already matches but whose `children` lists itself is still
      rewritten: that one record removes the self-edge, whether the parent changes
      (`bookmarks-write-move/self-listed-folder`) or already names the destination
      (`bookmarks-write-move/self-listed-in-destination`). "Sent alone" here describes
      the target's own record, never the POST: the destination is still rewritten by
      the placement bullet below when the move reorders it, so the same POST may carry
      the target and the destination. Whatever its `parentid` does, the target is never
      rewritten a second time;
    - each **source folder**, rewritten with the id removed from `children`. The
      target is never rewritten again among the source folders (its own rewrite is
      the record above). The source folders are, in this order and each at most once, excluding the
      destination: the kept folder named by the target's current `parentid`; the kept
      folder named by the action's `from` (the parent the client saw when it planned
      the move); and every other kept folder whose `children` still lists the id, in
      ascending id order. A folder is rewritten only when its `children` lists the id;
    - the destination, rewritten with the id at the action's `placement` among its
      **visible** children, when that changes its `children`. `placement` is
      `{end: true}`, `{start: true}`, `{before: id}` or `{after: id}`; absent means
      the end. `start` is the destination's first visible slot itself: the id is
      inserted at index 0 of that order, so it stays first when the fresh read's
      first child differs from the page's, and an initially empty folder holds it
      as its only child (`bookmarks-write-move/start-reordered`,
      `bookmarks-write-move/start-empty-folder`). It is what a drop just under an
      open folder sends: the slot is a relation of its own, never the page's
      current first child, which may be gone or an appended orphan the planner
      refuses.
      The visible children are the kept ids its `children` lists, then the kept records that only
      name it through `parentid`, by `dateAdded` then `id` — the tree's own order
      (§7.6 tree rule 1). They are resolved with the moved id out of them: `before`
      inserts at that sibling's position and `after` one past it. A sibling that is
      not among them — deleted, or moved out of the folder, since the page was drawn —
      falls back to the end. The one exception is an anchor the tree only appends
      under `unfiled` as an orphan (tree rule 2): it owns no child edge a move may
      rewrite, so placing next to it is `invalidTarget` rather than a silent move to
      the end, and the page refuses that drop
      (`bookmarks-write-move/anchor-appended-orphan-refused`), while ordinary
      parentid-only sibling reorders keep working
      (`bookmarks-write-move/visible-order-unlisted-middle`). The rewritten `children`
      is that visible order with the
      id inserted, so a reorder of a folder whose stored `children` is partial (some
      displayed children only have `parentid`) still lands where the page shows it
      (`bookmarks-write-move/visible-order-unlisted-end`,
      `bookmarks-write-move/visible-order-unlisted-middle`). Because the action names
      a relation and not a position, a fresh read whose order changed under the page
      still keeps the user's choice: a drop after `C` on a page of `[A,B,C]` that
      reads `[D,A,B,C]` writes `[D,B,C,A]`, not `[D,B,A,C]`
      (`bookmarks-write-move/anchor-order-changed`), and an anchor that is no longer a
      visible child of the destination appends
      (`bookmarks-write-move/anchor-missing-falls-back-to-end`). Ids the destination's
      `children` holds that are not visible (no kept record, or a reserved id) keep an
      entry after the visible ones.

    Every other field of every rewritten record is unchanged. A move whose records
    would all stay unchanged sends nothing and still reports `moved`. Re-planning
    after a 412 or a partial 200 (rule 1) is the same computation against the fresh
    read. Because the source folders come from the fresh read and not only from
    `from`, a retry after the target and destination were stored still repairs a
    source folder that kept listing the id, even one `from` never named: the page's
    `from` is the parent the user saw, which need not be the parent the first POST
    rewrote (`bookmarks-write-move`, `bookmarks-write-move/retry-stale-from`).

**Fixtures.** `shared/contract/fixtures/bookmarks/` holds cleartext wire-level
vectors; they are not platform models.

- `bookmarks-decode-table` is multi-case: `input` is one cleartext record, `expect`
  is `{dropped, reason?, kind?, id?, parentid?, title?, bmkUri?, children?,
  dateAdded?, preserved?}`. `reason` is one of `tombstone`, `missingId`,
  `missingParentid`, `missingBmkUri`, `unsupportedType`; `preserved` is asserted only
  by the case that pins field preservation; `parentid` is `null` for `places`. The
  cases `deleted-number` and `deleted-string` pin that `deleted: 1` and
  `deleted: "true"` decode normally instead of becoming tombstones.
- `bookmarks-tree` is multi-case: `input.records` is the whole collection and
  `expect.top` is `[{id, title, kind, children: […]}]`, recursive, with
  `children: []` on leaves. Case `full` is the original vector (listed order, unlisted
  children by `dateAdded`/`id`, ghost id, orphan at the end of `unfiled`, cycle guard,
  empty root hidden); `reserved-child-ids` pins that listed and unlisted reserved ids
  are skipped on child edges while the roots stay top level; and
  `orphan-synthetic-unfiled` pins the display-only `unfiled` root created when the
  collection has orphans but no kept `unfiled` record. `orphan-synthetic-unfiled-marked`
  is the same input with `expect.synthetic` listing the top-level ids that must carry
  the synthetic marker (every other top-level node must not). A case without
  `expect.synthetic` makes no claim about the marker.
- `bookmarks-write-*` are `input.collection` (the records as read),
  `input.metaGlobal` (the parsed meta/global payload, or `null`) and `input.action`
  (`{type: "add", id, bmkUri, title, dateAdded, parentid?}` for add, `{type: "rename",
  id, title}` for rename, `{type: "delete", id, expectedBmkUri?}` for delete,
  `{type: "move", id, parentid, placement?, from?, expectedBmkUri?}` for move, where `placement` is
  `{end: true}`, `{start: true}`, `{before: id}` or `{after: id}`; `expectedBmkUri` is the
  optional expected URL of rule 6 and `parentid` on an add the folder of rule 9). `expect.post` is the
  records of the single POST in order, or `null` when nothing is sent, and
  `expect.outcome` is one of `saved`, `alreadySaved`, `renamed`, `deleted`, `moved`, `changed`,
  `restored`, `notFound`, `mobileOccupied`, `invalidTarget`, `readOnly`. The action
  carries `id` and `dateAdded` explicitly in place of the random id and clock, so
  tests are deterministic.
- `input.previous` is optional and only present on retry vectors: `{success: [ids],
  failed: {id: reason}}`, the per-record body of this client's immediately previous
  POST for the same action, with `null` meaning no previous POST, exactly as the
  server sent it. It drives the recovery rules of write rules 4 and 7 through the
  normalized failure map of rule 1: an id absent from both `success` and `failed`
  counts as failed (`missing`). A retry vector's `expect.post` holds only the records
  still missing.
- `bookmarks-write-readonly` has two cases: version `1`, and a `bookmarks` engine that
  is absent. `bookmarks-write-delete-reserved` has two: a reserved root id and a
  folder id. `bookmarks-write-add-recovery` started with three: still under `mobile`,
  already listed, and moved. `bookmarks-write-delete-recovery` started with two: the
  parent retry, and an absent target with no previous POST reporting `notFound`.
- **Second-round additions.** `bookmarks-decode-table` gains `dateAdded-fractional`,
  `dateAdded-negative`, `dateAdded-out-of-range`, `dateAdded-string` and
  `dateAdded-boolean`, pinning decoding rule 6: truncation toward zero, and
  absent-not-dropped for a non-number, an out-of-range value and a boolean, with the
  raw value asserted through `preserved`. `bookmarks-tree` gains
  `date-added-ordering`, where an unlisted folder's children order by the decoded
  millisecond value, absent (string, boolean, `1e20`, missing) sorting as `0` and
  ties broken by `id`. `bookmarks-write-add-recovery` gains `mobile-absent`,
  `mobile-tombstoned`, `mobile-occupied` and `mobile-unreported`; the last has
  `previous.failed` empty and `mobile` absent from `success`, so only the normalized
  failure map makes the retry rewrite the folder. `bookmarks-write-delete-recovery`
  gains `parent-unreported` (the same normalization for a parent repair),
  `restored-target` (previous success, live target, parent still lists it →
  `restored`, nothing sent) and `restored-url-changed` (the same with a differing
  `expectedBmkUri` → `changed`). `bookmarks-write-delete-parent-unlisted` is the
  delete whose `parentid` folder does not list the id: a tombstone-only POST.
- **Third-round additions.** `bookmarks-write-move` gains
  `descendant-parentid-only` (the destination is a child of the target only through
  its `parentid`; the move is `invalidTarget` with no request),
  `visible-order-unlisted-end` and `visible-order-unlisted-middle` (a reorder inside
  a folder whose `children` omits displayed children; the POST writes the visible
  order with the id next to the chosen sibling) and `retry-stale-from` (a partial 200
  where `from` names `toolbar` but the first POST rewrote `f-work`; the retry repairs
  `f-work` from the fresh read).
- **Fourth-round addition.** Rule 10's move action names a `placement` (a sibling
  relation) instead of an `index` (a position). `bookmarks-write-move` gains
  `anchor-order-changed` (the page showed `[A,B,C]` and the user dropped `A` after
  `C`; the fresh read is `[D,A,B,C]`, and the POST writes `[D,B,C,A]`) and
  `anchor-missing-falls-back-to-end` (the anchor is no longer a visible child of the
  destination, so the id is appended).
- **Fifth-round addition.** `placement` also accepts `{start: true}`, the
  destination's first visible slot resolved against the fresh read (a drop just
  under an open folder sends it instead of naming the page's first child).
  `bookmarks-write-move` gains `start-reordered` (the page showed the folder as
  `[B,C]`, the fresh read is `[C,B]`, and the POST writes `[A,C,B]`) and
  `start-empty-folder` (an initially empty destination receives the id at index 0).

---

## 8. Explicitly non-contractual

The following are implementation details and MUST NOT be treated as part of this
contract or used to infer wire behavior:

- **Local snapshot cache** (`spaces-cache.json` and equivalents): platform internal
  and explicitly exempt from versioning (§10). The platforms already differ: iOS
  `Codable` writes items as `{"tab": {"_0": {…}}}` / `{"split": {"_0": {…}}}`-style
  enum encodings, while Android writes `{"type": "tab", "tab": {…}}`. No fixture
  covers the cache, and no cross-platform compatibility is required.
- UI strings and copy, including error presentation.
- `DemoCatalog` sample content.
- Favicon fetching/selection and caching.
- Threading, scheduling, retry cadence, logging and log wording.
- Header values beyond those pinned by §4–§7 (e.g. `User-Agent`).
- The app-level safe-sync switch that decides whether writes use the conditional
  headers of §7.2. It is a local implementation detail and MUST NOT be treated as
  part of the wire contract; §7.2 describes the wire behavior only.

---

## 9. Known leniencies (tolerated until fixed)

These are real divergences today. They are tolerated so both apps can pass the
fixtures, but fixtures do not pin them and future work SHOULD remove them:

1. **Layout non-array bucket.** If a bucket value inside `layout.data.essentials` is
   not an array, Android skips just that bucket while iOS discards `essentials`
   entirely. The contract target is: drop the malformed bucket, keep the others.
2. **Theme dot with unrecognized `c`.** If a dot object's `c` is an unrecognized type
   (e.g. an array of strings), iOS keeps a gray-fallback dot
   (`(0.5, 0.5, 0.5)` → `#808080`) while Android drops the dot/theme. The contract
   target is a gray-fallback dot.
3. **BSO base64 leniency.** Android falls back to a MIME base64 decoder when strict
   decoding fails; iOS is strict. Emitting non-strict base64 is not contractual and
   Android's tolerance is a convenience only.
4. **Hawk derived resource path.** `java.net.URL` keeps percent-escapes in `path`
   while Swift `URL.path` decodes them. Call sites MUST pass the explicit verbatim
   `resource` (§5), which makes both platforms behave identically; relying on each
   URL parser's derived path is tolerated only because explicit resources are always
   supplied.

---

## 10. Versioning and change process

- **Fixture immutability.** Within a major contract version, a published fixture's
  `input` and `expect` MUST NOT change. Corrections are made by adding a new fixture
  (or a new case) and marking the old one obsolete in this document's changelog.
- **Breaking changes** — requiring new fields, changing a field's type/meaning,
  changing crypto, Hawk, or encoding output, or removing tolerance — require a new
  major `contract` value (`2`) and a parallel fixture set. Both platforms are updated
  in lockstep.
- **Non-breaking changes** — clarifying prose, adding fixtures for behavior that is
  already contractual, or widening tolerance — may happen within major 1.
- The local snapshot cache (§8) is exempt: it may change shape without a contract
  version bump, provided each platform still migrates its own old caches.
- Definition of conformance: `ios/` and `android/` both pass every fixture whose
  top-level `contract` equals the version they implement, as verified by each
  platform's test suite reading the shared JSON files.

---

## 11. Changelog

- **2026-12-08 — A synthetic `unfiled` root is never a destination; "alone" is the
  target record.** §7.6 tree rule 3 now requires the display-only `unfiled` root to
  carry a synthetic marker in the tree model and to be hidden from destination
  pickers; the new `bookmarks-tree` case `orphan-synthetic-unfiled-marked` pins it
  with `expect.synthetic` (the published `orphan-synthetic-unfiled` keeps its
  expectation, and a case without `expect.synthetic` makes no claim about the
  marker). Rule 10's target bullet says the target is rewritten exactly
  once, and that "sent alone" describes that record and never the whole POST (a
  reorder still carries the destination). Added fixture case
  `bookmarks-write-move/self-listed-in-destination` for a self-listed folder whose
  `parentid` already names the destination. Contract-Version stays 1: the wire format
  is unchanged.

- **2026-12-08 — Bookmark moves can pin the URL.** §7.6 rule 10's move action takes
  an optional `expectedBmkUri`; a target whose fresh `bmkUri` differs is `changed`
  with no request, so moving a copy across sources never drops the origin for a
  record another client repointed. Added fixture cases `url-matches` and
  `url-changed`. Contract-Version stays 1: the wire format is unchanged.
- **2026-12-08 — Bookmark moves name a sibling relation.** §7.6 rule 10's move
  action sends a `placement` (`{end: true}`, `{before: id}` or `{after: id}`)
  instead of an `index`, resolved against the fresh read's visible children. The
  user's chosen relation therefore survives an order change on the server between
  the page read and the write, and an anchor that is no longer a visible child of
  the destination falls back to the end. Added fixture cases `anchor-order-changed`
  and `anchor-missing-falls-back-to-end`; every existing `bookmarks-write-move`
  case keeps its expected POST. Contract-Version stays 1: the wire format is
  unchanged and only the planner's input is described differently.
- **2026-12-07 — Bookmark folders and moves.** §7.6 rules 9 and 10: an add may name
  a kept folder other than `mobile` (`bookmarks-write-add-folder`), and a move
  re-parents or reorders a kept bookmark, separator or folder with one POST of the
  target, its source folders and the destination (`bookmarks-write-move`). Folder
  `parentName` is the root id or the folder title.
- **2026-12-07 — Bookmarks second round.** §7.6 now pins the remaining edge cases:
  `dateAdded` decodes identically everywhere (finite signed-64-bit numbers truncated
  toward zero; non-numbers, booleans, NaN, ±infinity and out-of-range values decode
  as absent, never drop the record, and are still re-uploaded raw); retry planning
  uses a normalized failure map (literal `failed` ∪ requested ids absent from
  `success`), and a zero-byte or non-array 200 is a malformed page while 404 reads as
  an empty collection; a WBO that decrypts to `{}` is valid and writes proceed, while
  a missing, undecryptable or non-object payload aborts; add recovery creates a
  missing `mobile` folder and reports `mobileOccupied` for an occupied one; a delete
  reports `notFound` for an id that is only a tombstone (unless rule 7 owns it),
  sends a tombstone alone when the parent does not list the target, and `changed`
  always means "not removed"; a retry after an accepted tombstone that finds a live
  target reports `restored` (or `changed` on a URL mismatch), sends nothing and never
  rewrites that parent. Added fixture `bookmarks-write-delete-parent-unlisted`, five
  `bookmarks-decode-table` cases (`dateAdded-*`), one `bookmarks-tree` case
  (`date-added-ordering`), four `bookmarks-write-add-recovery` cases
  (`mobile-absent`, `mobile-tombstoned`, `mobile-occupied`, `mobile-unreported`) and
  three `bookmarks-write-delete-recovery` cases (`parent-unreported`,
  `restored-target`, `restored-url-changed`). Contract-Version stays 1: the wire
  format is unchanged and the additions only make existing semantics precise.

- **2026-12-07 — Bookmarks edge cases.** §7.6 now pins what the first cut left
  implicit: reserved ids are roots and never child edges (listed or unlisted); a
  display-only `unfiled` root is synthesized when orphans exist without an `unfiled`
  record; only the JSON boolean `true` in `deleted` is a tombstone; write planning
  reads are strict (every WBO must decrypt, and pagination continues while a next
  offset is offered even on an empty page); the write is one conditional POST whose
  records apply independently, with no atomicity claim; delete refuses reserved ids
  and non-bookmark/separator kinds, honours an optional expected `bmkUri`
  (`changed`), rewrites only the folder named by the target's `parentid`, and knows
  the half-applied recovery and `notFound`-after-412 cases; add reports
  `mobileOccupied` for a non-folder `mobile` and knows its half-applied recovery.
  Added fixtures `bookmarks-write-delete-url-changed`, `bookmarks-write-delete-reserved`,
  `bookmarks-write-delete-parent-only`, `bookmarks-write-add-mobile-occupied`,
  `bookmarks-write-add-recovery`, `bookmarks-write-delete-recovery`, two
  `bookmarks-tree` cases (`reserved-child-ids`, `orphan-synthetic-unfiled`; `full` is
  the original vector unchanged) and two `bookmarks-decode-table` cases
  (`deleted-number`, `deleted-string`). Contract-Version stays 1: the wire format is
  unchanged and the additions only make existing semantics precise.

- **2026-12-06 — Bookmarks collection.** Added §7.6: the Firefox Sync `bookmarks`
  collection that backs the Zen bookmark source — record decoding (bookmark, folder,
  separator; query/livemark/unknown dropped; unknown fields preserved), the fixed root
  set and display names, tree building (listed order, unlisted children by
  `dateAdded`/`id`, orphans at the end of `unfiled`, cycle guard, empty roots hidden),
  and the version-2-gated writes (one conditional POST, add into `mobile`, rename,
  delete by tombstone plus parent rewrite). Added 8 cleartext fixtures under
  `shared/contract/fixtures/bookmarks/`. Contract-Version stays 1: a new collection
  only, no change to the `spaces` wire format.

- **2026-11-06 — Dead sessions.** §7.1 now defines when a client signs out by itself:
  only on HTTP `401` with `errno` `110` for the current sign-in. Added the matching
  cases to fixture `auth-errno-103`. Contract-Version stays 1: no wire change.

- **2026-10-27 — Essentials grouping resolves automatically.** Zen 1.23
  registers `zen.workspaces.separate-essentials` for sync. §7.4 now resolves the
  grouping from that pref alone — a present `null` value is the untouched default
  `true` — and infers from the layout buckets only when the pref is absent. The
  app-level override is gone. Added fixture `wire-prefs-separate-essentials`.
  Contract-Version stays 1: no wire change, and the resolution only makes §7.4
  precise.
- **2026-10-09 — Write preconditions.** Added §7.5: a `meta/global` engine-version
  gate (fixture `wire-meta-global-write-gate`), complete planning reads, no
  synthesized parents, fail-closed removals on undecryptable records, preservation of
  unknown cleartext fields, and key-record validation. §7.2 now states that a
  multi-record POST is conditioned as a whole but applied per record, that partial
  outcomes are retried once like a 412, that a missing collection timestamp is
  sent as `"0"`, and that a retried edit finding its target half-applied
  completes it rather than reporting a no-op. Contract-Version stays 1: the wire
  format is unchanged and the new rules only make clients refuse unsafe writes.

- **2026-10-04 — Essentials merge de-duplication by URL.** When merging essentials
  buckets for shared display, entries are now de-duplicated by URL across buckets
  (first occurrence wins), while duplicates within one bucket are preserved (§7.4).
  Added fixture `wire-layout-essentials-dup-url`. Contract-Version stays 1: additive
  and non-breaking (identical behavior for the common single-bucket case).
- **2026-09-12 — Normal-tabs capability.** Added the write-gating derived predicate
  (`normalTabsCapability`, §7) plus fixture `wire-prefs-normal-tabs-capability`.
  Contracts 1: additive derived behavior, no wire change; the read default `true`
  remains unchanged.
- **2026-09-12 — Essentials grouping.** Documented how the always-per-container wire
  layout maps to the desktop rendering modes (§7.4): optional
  `zen.workspaces.separate-essentials` in the `prefs` record, wire-bucket inference
  when absent, orphan-container handling, and the shared merge order. Contract-Version
  stays 1: clarifying prose plus an optional pref read.
- **2026-09-12 — Conditional writes and recorded HTTP exchanges.** 27 wire/crypto
  fixtures plus 11 recorded HTTP exchanges under `shared/contract/http/`;
  conditional-write semantics documented (§7.2) and the recording schema defined
  (§7.3). Contract-Version stays 1: additive and non-breaking.
- **2026-09-12 — Contract-Version 1 published.** Initial canonical contract plus 27
  golden fixtures: 16 wire-format vectors (spaces, tabs, folders, splits, layout,
  ignored records, prefs, hostile cases), 9 crypto/Hawk vectors (RFC 5869 HKDF,
  oldsync key bundle, BSO envelope valid/tampered, account-keys unbundle, client
  state, token material, Hawk resource MAC, payload hash), 1 BSO id
  percent-encoding vector and 1 FxA auth error-body mapping (§7.1, errno 103 →
  totpRequired). All crypto/Hawk expected values independently recomputed
  with a Python reference implementation (hashlib/hmac + AES-256-CBC).
