# SephLoop multi-account Backblaze B2 storage

## Purpose and scope

This design supports private B2 storage for original media posts. It does not create another Supabase project and does not move media that already uses Supabase Storage.

B2-managed media in scope:

- Original uploaded video files.
- Original uploaded photo files.
- Optional creator-selected cover images for legacy videos.
- Reusable sound audio retained by existing sound features.

Creator stories, direct-message attachments and group avatars currently use Supabase Storage buckets. They remain there and are not part of this B2 allocator.

## Account model

- The existing B2 connection is the primary account, code b2_primary, with stable ID 00000000-0000-0000-0000-000000000001.
- The primary account uses the Edge Function secret names B2_ENDPOINT, B2_REGION, B2_BUCKET, B2_KEY_ID and B2_APPLICATION_KEY.
- Additional account rows are not enabled for allocation by default. provider_authorized defaults to false. The allocator only considers accounts explicitly marked as authorized.
- Do not use multiple accounts to circumvent Backblaze storage limits, pricing or service restrictions. Additional accounts must not be enabled until Backblaze confirms the intended arrangement in writing. This is a technical multi-location capability, not a method to multiply free allowances.

## Balanced allocation

The database allocator selects the healthy eligible account with the lowest utilization percentage:

    (used_bytes + reserved_bytes) / allocation_limit_bytes

Before selection, it excludes accounts that are disabled, not provider-authorized, unhealthy, being reconciled, or unable to fit the requested reservation within their configured safe limit.

A transaction-scoped advisory lock serializes allocation decisions. Each upload reserves the declared original-file size before the Edge Function returns a presigned URL. Completion verifies the B2 object and commits the actual byte count. Expired or abandoned reservations are released only after the related pending upload has been cleaned up, or when no corresponding post row exists.

The primary account can continue in single-account legacy mode without an allocation limit. Before more than one account is eligible, every eligible account must have a configured safe capacity limit and a completed full-version usage reconciliation.

## File location and object inventory

Every post and reusable sound records storage_account_id. The storage_objects table records object keys, media kinds, sizes and lifecycle state. storage_reservations records temporary capacity holds.

Existing video and sound rows are backfilled to the primary account. No existing files are moved by the migration. New photos and videos are stored as original files; the post media_type identifies the type.

The account registry stores endpoints, regions, bucket names and credential-prefix references, never application-key secrets. Account 1 uses the legacy secret names. For an additional account whose registry prefix is B2_ACCOUNT_2, the backend secret names are:

- B2_ACCOUNT_2_KEY_ID
- B2_ACCOUNT_2_APPLICATION_KEY

The endpoint, region and bucket are stored in the account registry. Credentials must be set in Supabase Edge Function secrets. Never put them in Android or GitHub source.

## B2 object versions

Backblaze B2 retains object versions by default. Deleting by key alone can add a hide marker while older versions remain stored. SephLoop therefore lists object versions and permanently deletes specific versions when a post is deleted or an upload expires.

The upload completion path prunes superseded versions while retaining the verified current original object. No worker rewrites a video or generates a watermarked download.

A full reconciliation lists all versions, sums the sizes of every stored version (including hidden versions), and updates the per-key inventory and account total. This is required before an account can participate in multi-account allocation. Reconciliation temporarily pauses new allocations for the account; active upload reservations must finish first.

### Required Backblaze application-key capabilities

Use a standard, bucket-restricted application key for the exact bucket assigned to SephLoop. Do not use the master application key. Check the key's capabilities in Backblaze B2 Cloud Storage → Application Keys.

For the current S3-compatible operations in this repository, Account 1's key must include:

- listFiles — required for S3 List Objects, List Objects V2 and List Object Versions.
- readFiles — required for S3 HeadObject and GetObject operations.
- writeFiles — required for uploads and S3 deletion by object key/name.
- deleteFiles — required to permanently delete a specific object version using its VersionId.

Do not confuse listAllBucketNames with object listing. This repository uses ListObjectVersions; it does not need listAllBucketNames or listBuckets for that operation.

Backblaze references:
- https://www.backblaze.com/docs/cloud-storage-s3-compatible-app-keys
- https://www.backblaze.com/docs/cloud-storage-application-key-capabilities

If the existing key is missing any of the four required capabilities, do not change or replace it blindly. Confirm the bucket scope and create a replacement scoped key only when ready; store the new key securely in Supabase Edge Function secrets, then rotate the old key after a successful connection test. Never commit credentials to the repository.

## Health and failure handling

Before issuing an upload URL, the Edge Function verifies the selected account. If that account fails, it marks it unavailable, releases the reservation and tries another eligible account.

Health status affects new allocation, not the location of existing files. Playback and deletion always use the account recorded on the post or sound. Existing files are never silently redirected. A permanent move requires copy, verification and only then a metadata location update.

If an account is unavailable, new uploads can use another eligible account. Existing posts remain tied to the unavailable account and may be temporarily inaccessible. This design distributes files; it does not replicate or back up them.

## Implementation status

- The multi-account foundation migration and storage foreign-key index migration are applied to the hosted Supabase database.
- The primary B2 account is registered and has passed live health checks.
- Usage reconciliation is not complete, so additional B2 accounts must remain disabled.
- Current Android publishing uses video-upload-v2 and video-feed. The upload function verifies and publishes original video and photo files directly.
- FFmpeg worker code, Render deployment configuration, processing queue and watermark-download assets have been retired from this build.
- Before release, run the manual Android build and complete end-to-end upload, feed, profile and download tests. Do not create or enable additional B2 accounts yet.
