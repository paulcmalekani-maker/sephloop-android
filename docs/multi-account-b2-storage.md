# SephLoop multi-account Backblaze B2 storage

## Purpose and scope

This design extends the existing single-account B2 video pipeline. It does not create another Supabase project and does not move media that already uses Supabase Storage.

B2-managed media in scope:

- Uploaded video originals.
- Processed video files.
- Generated thumbnails and creator-selected covers.
- Extracted/reusable sound audio.

Creator stories, direct-message attachments and group avatars currently use Supabase Storage buckets. They remain there and are not part of this B2 allocator.

## Account model

- The existing B2 connection is the primary account, code `b2_primary`, with stable ID `00000000-0000-0000-0000-000000000001`.
- The primary account continues using the existing Edge Function and worker environment names: `B2_ENDPOINT`, `B2_REGION`, `B2_BUCKET`, `B2_KEY_ID`, `B2_APPLICATION_KEY`.
- Additional account rows are not enabled for allocation by default. `provider_authorized` defaults to false. The allocator only considers accounts explicitly marked as authorized.
- Do not use multiple accounts to circumvent Backblaze storage limits, pricing or service restrictions. Additional accounts must not be enabled until Backblaze confirms the intended arrangement in writing. This is a technical multi-location capability, not a method to multiply free allowances.

## Balanced allocation

The database allocator selects the healthy eligible account with the lowest utilization percentage:

`(used_bytes + reserved_bytes) / allocation_limit_bytes`

Before selection, it excludes accounts that are disabled, not provider-authorized, unhealthy, being reconciled, or unable to fit the requested reservation within their configured safe limit.

A transaction-scoped advisory lock serializes allocation decisions. Each upload reserves the declared source size plus the actual selected-cover size before the Edge Function returns a presigned URL. Completion verifies the B2 objects and commits the actual byte count. Expired or abandoned reservations are released only after the related pending upload has been cleaned up, or when no corresponding video row exists.

The primary account can continue in single-account legacy mode without an allocation limit. Before more than one account is eligible, every eligible account must have a configured safe capacity limit and a completed full-version usage reconciliation.

## File location and object inventory

Every video and reusable sound records `storage_account_id`. The `storage_objects` table records object keys, media kind, sizes and lifecycle state. `storage_reservations` records temporary capacity holds.

Existing video and sound rows are backfilled to the primary account. No existing files are moved by the migration.

The account registry stores endpoints, regions, bucket names and credential-prefix references, never application-key secrets. Account 1 uses the legacy secret names. For an additional account whose registry prefix is `B2_ACCOUNT_2`, the backend secret names are:

- `B2_ACCOUNT_2_KEY_ID`
- `B2_ACCOUNT_2_APPLICATION_KEY`

The endpoint, region and bucket are stored in the account registry. Credentials must be set independently in Supabase Edge Function secrets and the Render service's secret settings. Never put them in Android or GitHub source.

## B2 object versions

Backblaze B2 retains object versions by default. Deleting by key alone can add a hide marker while older versions remain stored. SephLoop therefore lists object versions and permanently deletes specific versions when a video is deleted, an upload expires, or the worker replaces a deterministic processing output.

The upload completion path prunes superseded versions while retaining the verified current source and cover. The worker removes previous versions before rewriting processed video, thumbnail or extracted sound keys.

A full reconciliation lists all versions, sums the sizes of every stored version (including hidden versions), and updates the per-key inventory and account total. This is required before an account can participate in multi-account allocation. The worker's `STORAGE_RECONCILE_ON_START=true` switch runs reconciliation for authorized accounts whose `usage_reconciled_at` is empty. Reconciliation temporarily pauses new allocations and processing claims for the account; active upload reservations and processing jobs must finish first.

### Required Backblaze application-key capabilities

Use a standard, bucket-restricted application key for the exact bucket assigned to SephLoop. Do not use the master application key. Check the key's capabilities in **B2 Cloud Storage → Application Keys**.

For the current S3-compatible operations in this repository, Account 1's key must include:

- `listFiles` — required for S3 `List Objects`, `List Objects V2`, and `List Object Versions`, which the worker uses for reconciliation and permanent-version cleanup.
- `readFiles` — required for S3 `HeadObject` and `GetObject` operations.
- `writeFiles` — required for uploads and S3 deletion by object key/name.
- `deleteFiles` — required to permanently delete a specific object version using its VersionId.

Do not confuse `listAllBucketNames` with object listing. Backblaze maps `listAllBucketNames` to S3 `List Buckets`, while `listFiles` maps to S3 `List Objects`, `List Objects V2`, and `List Object Versions`. This repository uses `ListObjectVersions`; it does not need `listAllBucketNames` or `listBuckets` for that operation.

Backblaze references:
- [S3-compatible application keys and capability-to-operation mapping](https://www.backblaze.com/docs/cloud-storage-s3-compatible-app-keys)
- [Application key capabilities](https://www.backblaze.com/docs/cloud-storage-application-key-capabilities)

If the existing key is missing any of the four required capabilities, do not change or replace it blindly. Confirm the bucket scope and create a replacement scoped key only when ready; store the new key securely in Supabase Edge Function secrets and the Render service's secret settings, then rotate the old key after a successful connection test. Never commit credentials to the repository.

## Health and failure handling

The worker checks enabled, provider-authorized accounts every five minutes using the B2 bucket endpoint and records health status. Before issuing an upload URL, the Edge Function also verifies the selected account. If that account fails, it marks it unavailable, releases the reservation and tries another eligible account.

Health status affects new allocation, not the location of existing files. Playback, processing and deletion always use the account recorded on the video or sound. Existing files are never silently redirected. A permanent move requires copy, verification and only then a metadata location update.

If an account is unavailable, new uploads can use another eligible account. Existing videos remain tied to the unavailable account and may be temporarily inaccessible. This design distributes files; it does not replicate or back up them.

## Implementation status

Current repository changes are on `main`:

- Database migration: `supabase/migrations/20261231090000_multi_account_b2_storage_foundation.sql`.
- Shared Edge Function storage helper: `supabase/functions/_shared/b2-storage.ts`.
- Account-aware upload, feed and sound functions.
- Account-aware FFmpeg worker, health checks, reservation cleanup and usage reconciliation.
- Worker environment and setup documentation.

The multi-account foundation migration (20270101003309) and the storage foreign-key index migration (20270101183454) are applied to the hosted Supabase database. The primary B2 account is registered and has passed live health checks. Its usage reconciliation is not complete, so additional B2 accounts must remain disabled.

The current Android upload route is video-upload-v2, deployed as version 3. It sends the original video to B2 and places the video in the Render processing queue. The worker creates the playback MP4, thumbnail and watermarked download. The older video-upload function remains deployed only for older app builds.

The Render worker has completed earlier jobs, but one processing job is currently still pending. The Render service must be checked before the new upload flow is treated as ready. The latest source sets Render auto-deploy on and removes the duplicate Docker Compose route, but the live Render service state and its secret settings cannot be confirmed from this repository.

Before release, run the manual Android/worker build, confirm the Render worker is Live with all required secrets, then run the current storage smoke test. Do not create or enable additional B2 accounts yet.
