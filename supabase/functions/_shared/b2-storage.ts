import type { SupabaseClient } from "npm:@supabase/supabase-js@2.121.0";
import { HeadBucketCommand, S3Client } from "npm:@aws-sdk/client-s3@3.850.0";

export type StorageAccount = {
  id: string;
  account_code: string;
  display_name: string;
  endpoint: string | null;
  region: string | null;
  bucket: string | null;
  credential_prefix: string;
  enabled: boolean;
  allocation_enabled: boolean;
  health_status: string;
};

export type StorageConnection = {
  account: StorageAccount;
  bucket: string;
  client: S3Client;
};

type Reservation = {
  reservation_id: string;
  storage_account_id: string;
  account_code: string;
  endpoint: string | null;
  region: string | null;
  bucket: string | null;
  credential_prefix: string;
};

const PRIMARY_ACCOUNT_ID = "00000000-0000-0000-0000-000000000001";

function requiredEnv(name: string): string {
  const value = Deno.env.get(name);
  if (!value) throw new Error(`Missing storage configuration: ${name}`);
  return value;
}

export async function getStorageConnection(
  admin: SupabaseClient,
  storageAccountId: string,
): Promise<StorageConnection> {
  const { data, error } = await admin
    .from("storage_accounts")
    .select("id,account_code,display_name,endpoint,region,bucket,credential_prefix,enabled,allocation_enabled,health_status")
    .eq("id", storageAccountId)
    .maybeSingle();

  if (error) throw new Error("Unable to load the selected storage account.");
  if (!data) throw new Error("The video's storage account no longer exists.");

  const account = data as StorageAccount;
  // Health status controls new allocations, not access to existing objects.
  // Existing videos must remain addressable while an account is degraded or recovering.
  if (!account.enabled) {
    throw new Error("The video's storage account is disabled for access.");
  }

  const prefix = account.credential_prefix;
  if (!/^[A-Z][A-Z0-9_]{1,50}$/.test(prefix)) {
    throw new Error("The storage account credential reference is invalid.");
  }

  const isPrimary = account.id === PRIMARY_ACCOUNT_ID || account.account_code === "b2_primary";
  const endpoint = account.endpoint ?? Deno.env.get(isPrimary ? "B2_ENDPOINT" : `${prefix}_ENDPOINT`);
  const region = account.region ?? Deno.env.get(isPrimary ? "B2_REGION" : `${prefix}_REGION`);
  const bucket = account.bucket ?? Deno.env.get(isPrimary ? "B2_BUCKET" : `${prefix}_BUCKET`);
  const accessKeyId = requiredEnv(isPrimary ? "B2_KEY_ID" : `${prefix}_KEY_ID`);
  const secretAccessKey = requiredEnv(isPrimary ? "B2_APPLICATION_KEY" : `${prefix}_APPLICATION_KEY`);

  if (!endpoint || !endpoint.startsWith("https://") || !region || !bucket) {
    throw new Error("The selected storage account is missing its endpoint, region or bucket configuration.");
  }

  return {
    account,
    bucket,
    client: new S3Client({
      region,
      endpoint,
      forcePathStyle: true,
      credentials: { accessKeyId, secretAccessKey },
    }),
  };
}

export async function verifyStorageAccountHealth(
  admin: SupabaseClient,
  storageAccountId: string,
): Promise<StorageConnection> {
  const checkedAt = new Date().toISOString();
  try {
    const storage = await getStorageConnection(admin, storageAccountId);
    await storage.client.send(new HeadBucketCommand({ Bucket: storage.bucket }));
    const { error } = await admin.from("storage_accounts").update({
      health_status: "healthy",
      last_health_check_at: checkedAt,
      last_health_error: null,
    }).eq("id", storageAccountId);
    if (error) throw new Error("Unable to record storage account health.");
    return storage;
  } catch (error) {
    const detail = (error instanceof Error ? error.message : String(error)).slice(0, 1000);
    await admin.from("storage_accounts").update({
      health_status: "unavailable",
      last_health_check_at: checkedAt,
      last_health_error: detail,
    }).eq("id", storageAccountId);
    throw new Error("The selected storage account failed its connectivity check.");
  }
}

export async function reserveStorageCapacity(
  admin: SupabaseClient,
  requestedBytes: number,
  videoId: string,
  expiresAt: string,
): Promise<Reservation> {
  const { data, error } = await admin.rpc("reserve_b2_storage", {
    p_requested_bytes: requestedBytes,
    p_video_id: videoId,
    p_expires_at: expiresAt,
  });
  if (error) {
    const message = String(error.message ?? "");
    if (message.includes("no_healthy_storage_accounts")) {
      throw new Error("No healthy storage account is currently available.");
    }
    if (message.includes("storage_capacity_configuration_required")) {
      throw new Error("Storage capacity must be configured and reconciled before multiple accounts can be enabled.");
    }
    if (message.includes("no_storage_capacity_available")) {
      throw new Error("All enabled storage accounts have reached their safe allocation limits.");
    }
    throw new Error("Unable to reserve storage capacity.");
  }
  const reservation = Array.isArray(data) ? data[0] : data;
  if (!reservation?.reservation_id || !reservation?.storage_account_id) {
    throw new Error("The storage allocator returned an incomplete reservation.");
  }
  return reservation as Reservation;
}

export async function finalizeStorageReservation(
  admin: SupabaseClient,
  reservationId: string,
  actualBytes: number,
  objects: Array<{
    object_key: string;
    object_kind: string;
    size_bytes: number;
    content_type: string;
  }>,
): Promise<void> {
  const { error } = await admin.rpc("finalize_b2_storage_reservation", {
    p_reservation_id: reservationId,
    p_actual_bytes: actualBytes,
    p_objects: objects,
  });
  if (error) throw new Error("Unable to finalize the storage reservation.");
}

export async function releaseStorageReservation(
  admin: SupabaseClient,
  reservationId: string | null | undefined,
  expired = false,
): Promise<void> {
  if (!reservationId) return;
  const { error } = await admin.rpc("release_b2_storage_reservation", {
    p_reservation_id: reservationId,
    p_expired: expired,
  });
  if (error) throw new Error("Unable to release the storage reservation.");
}

export async function recordStorageObject(
  admin: SupabaseClient,
  storageAccountId: string,
  object: {
    object_key: string;
    object_kind: string;
    size_bytes: number;
    content_type?: string | null;
    video_id?: string | null;
  },
): Promise<void> {
  const { error } = await admin.rpc("record_b2_storage_object", {
    p_storage_account_id: storageAccountId,
    p_object_key: object.object_key,
    p_object_kind: object.object_kind,
    p_size_bytes: object.size_bytes,
    p_content_type: object.content_type ?? null,
    p_video_id: object.video_id ?? null,
  });
  if (error) throw new Error("Unable to record the stored object.");
}

export async function markStorageObjectsDeleted(
  admin: SupabaseClient,
  storageAccountId: string,
  objectKeys: string[],
): Promise<void> {
  if (!objectKeys.length) return;
  const { error } = await admin.rpc("mark_b2_storage_objects_deleted", {
    p_storage_account_id: storageAccountId,
    p_object_keys: objectKeys,
  });
  if (error) throw new Error("Unable to update the storage object inventory.");
}

export { PRIMARY_ACCOUNT_ID };
