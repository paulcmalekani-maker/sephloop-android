# Backblaze B2 original-media storage setup

## Private B2 bucket

1. Create a private Backblaze B2 bucket for SephLoop.
2. Create an application key restricted to that bucket.
3. Give the key the read, write, list and delete access needed for direct upload, verification, playback, downloads and cleanup.
4. Keep all B2 keys out of Android code, BuildConfig and Git.

## Supabase secrets

The Supabase Edge Functions use these server-side values:

- B2_ENDPOINT
- B2_REGION
- B2_BUCKET
- B2_KEY_ID
- B2_APPLICATION_KEY

Keep them in Supabase Edge Function Secrets. The Android app must never receive these keys or the Supabase service-role key.

## Original-media publishing

The first-build post flow supports one original file per post:

- Video: MP4, MOV or WebM, maximum 500 MB and 10 minutes.
- Photo: JPEG, PNG or WebP, maximum 50 MB.

The Android app requests a short-lived signed PUT URL from video-upload-v2 and uploads the file directly to B2. The completion action checks the stored object's size and content type, finalizes storage accounting and marks the post published. The post becomes eligible for the feed and creator gallery immediately after verification.

Video playback and downloads use the original source object. Photo posts display and download the original image object. No FFmpeg worker, Render service, transcoding, watermark generation or processed download copy is required.

## Check an upload

After uploading a test post:

1. Confirm the upload action returns a secure signed B2 URL.
2. Confirm the B2 object is stored with the original file size and content type.
3. Confirm the completion action returns status published.
4. Confirm the post appears in the feed and the creator's Posts gallery.
5. Confirm playback/display, likes, comments and original-file download work for the selected media type.

If the post is not published, inspect the video-upload-v2 Edge Function logs and the matching video row. Do not wait for a processing worker; no worker queue is used in this build.

## Retired worker services

The FFmpeg worker source, Render configuration, processing queue and worker build job have been removed. A Render service created by an earlier deployment is external to this repository. Pause or delete that old service in the Render dashboard so it does not continue running or retrying obsolete queue requests.

## Cloudflare

The separate sephloop-api Cloudflare Worker is not part of this system. It does not upload, process, store or download posts. Do not put Supabase or B2 secrets there.
