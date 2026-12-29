-- Three things from the 1.6.0 sweep:
-- 1. push_rows limits how much one account can store, so nobody can fill the database for
--    everyone, and refreshes the planner's statistics after a large upload.
-- 2. backup_restores records when rows were lost or an old copy was put back.
-- 3. check_in_device answers with the latest of those times, so phones send everything again.
-- Older apps ignore the answer. Tests: supabase/tests/push_rows.sql and devices.sql.

-- ---- 1. push_rows ----

-- As in 20261026000000_audit_hardening.sql, apart from the per-account limits, the lock that
-- makes them hold for simultaneous calls, and the analyze at the end.
create or replace function public.push_rows(rows jsonb)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    uid uuid := auth.uid();
    -- Client clocks decide last-write-wins; a clock more than a day ahead is a broken
    -- device, and letting it through would freeze every other device's writes to the row.
    max_updated_at bigint := (extract(epoch from clock_timestamp()) * 1000)::bigint + 86400000;
    -- Around ten years of daily training; 50 MB is several times what that many rows take.
    row_cap constant integer := 100000;
    byte_cap constant bigint := 50 * 1024 * 1024;
    rows_before bigint;
    bytes_before bigint;
    rows_after bigint;
    bytes_after bigint;
    written integer;
begin
    if uid is null then
        raise exception 'not signed in' using errcode = '42501';
    end if;
    if rows is null or jsonb_typeof(rows) <> 'array' or jsonb_array_length(rows) > 1000 then
        raise exception 'push_rows takes an array of at most 1000 rows' using errcode = '22023';
    end if;
    if exists (select 1 from jsonb_array_elements(rows) r where jsonb_typeof(r) <> 'object') then
        raise exception 'push_rows: every row must be a JSON object' using errcode = '22023';
    end if;
    if exists (
        select 1 from jsonb_array_elements(rows) r
        where r->>'table_name' not in (
                'exercise', 'user_profile', 'body_weight_entry', 'plan', 'plan_day', 'plan_exercise',
                'workout_session', 'session_exercise', 'set_entry', 'personal_record', 'recommendation',
                'scheduled_session')
           or coalesce(octet_length(r->>'payload'), 0) > 16384
           or r->>'sync_id' is null or length(r->>'sync_id') > 100
    ) then
        raise exception 'push_rows: unknown table, missing id or oversized row' using errcode = '22023';
    end if;
    -- A live row carries its columns as an object; a deleted row has no payload.
    if exists (
        select 1 from jsonb_array_elements(rows) r
        where not (
            coalesce(jsonb_typeof(r->'payload'), 'null') = 'object'
            or (coalesce(jsonb_typeof(r->'payload'), 'null') = 'null'
                and coalesce(jsonb_typeof(r->'deleted_at'), 'null') = 'number')
        )
    ) then
        raise exception 'push_rows: payload must be a JSON object, or null for a deleted row' using errcode = '22023';
    end if;
    -- Times are whole milliseconds. Checked for type first so the range check can cast.
    if exists (
        select 1 from jsonb_array_elements(rows) r
        where coalesce(jsonb_typeof(r->'updated_at'), 'null') <> 'number'
           or coalesce(jsonb_typeof(r->'deleted_at'), 'null') not in ('number', 'null')
    ) then
        raise exception 'push_rows: updated_at and deleted_at must be times in milliseconds' using errcode = '22023';
    end if;
    if exists (
        select 1 from jsonb_array_elements(rows) r
        where (r->>'updated_at')::numeric <> floor((r->>'updated_at')::numeric)
           or (r->>'updated_at')::numeric < 0
           or (r->>'updated_at')::numeric > max_updated_at
           or (r->>'deleted_at' is not null and (
                   (r->>'deleted_at')::numeric <> floor((r->>'deleted_at')::numeric)
                or (r->>'deleted_at')::numeric < 0
                or (r->>'deleted_at')::numeric > max_updated_at))
    ) then
        raise exception 'push_rows: updated_at and deleted_at must be whole milliseconds, not more than a day in the future' using errcode = '22023';
    end if;
    -- The upsert can't change one row twice in a statement; say so instead of failing on it.
    if exists (
        select 1 from jsonb_array_elements(rows) r
        group by r->>'table_name', r->>'sync_id'
        having count(*) > 1
    ) then
        raise exception 'push_rows: the same row appears more than once in one batch' using errcode = '22023';
    end if;
    -- One call at a time per account, or parallel calls would all fit under the limits below.
    perform pg_advisory_xact_lock(hashtextextended('push_rows ' || uid, 0));
    select count(*), coalesce(sum(pg_column_size(payload)), 0) into rows_before, bytes_before
    from public.sync_rows where user_id = uid;

    with incoming as (
        select *
        from jsonb_to_recordset(rows) as r(table_name text, sync_id text, payload jsonb, updated_at bigint, deleted_at bigint)
    ),
    upserted as (
        insert into public.sync_rows (user_id, table_name, sync_id, payload, updated_at, deleted_at, server_updated_at)
        select uid, table_name, sync_id, payload, updated_at, deleted_at, clock_timestamp()
        from incoming
        on conflict (user_id, table_name, sync_id) do update
            set payload = excluded.payload,
                updated_at = excluded.updated_at,
                deleted_at = excluded.deleted_at,
                server_updated_at = clock_timestamp()
            where excluded.updated_at > public.sync_rows.updated_at
        returning 1
    )
    select count(*)::integer into written from upserted;

    -- Per-account limits, checked after writing (raising undoes it). Only growth is refused, so an
    -- account at its limit can still edit, delete and send its rows again.
    select count(*), coalesce(sum(pg_column_size(payload)), 0) into rows_after, bytes_after
    from public.sync_rows where user_id = uid;
    if rows_after > row_cap and rows_after > rows_before then
        raise exception 'push_rows: this account has reached its limit of % synced rows', row_cap using errcode = '54000';
    end if;
    if bytes_after > byte_cap and bytes_after > bytes_before then
        raise exception 'push_rows: this account has reached its limit of % MB', byte_cap / 1048576 using errcode = '54000';
    end if;

    -- A new account's first upload: until the planner has seen the account's rows it expects
    -- one of them, and the workout views take seconds to minutes instead of milliseconds.
    -- Autovacuum gets there too, but up to a minute later. Only each time the account doubles,
    -- since analyze reads a sample of everyone's rows and only one can run at a time.
    if rows_after >= 256 and floor(log(2, rows_after)) > floor(log(2, greatest(rows_before, 1))) then
        analyze public.sync_rows;
    end if;
    return written;
end;
$$;

revoke all on function public.push_rows(jsonb) from public, anon;
grant execute on function public.push_rows(jsonb) to authenticated;

-- ---- 2. Restores ----

-- After rows were lost, or an old copy of the database was put back, add a row in the SQL editor
-- (docs/platform/infrastructure.md, "Backups"):
--   insert into public.backup_restores default values;
-- A time, not a counter: the restored copy may have an older counter that phones already saw.
create table if not exists public.backup_restores (
    restored_at timestamptz primary key default now()
);

alter table public.backup_restores enable row level security;
-- No policies and no grants: only definer functions and the SQL editor see it.
revoke all on table public.backup_restores from public, anon, authenticated;

-- ---- 3. check_in_device ----

-- As in 20261028000000_devices_and_admin.sql, but it returned nothing. Changing what a function
-- returns takes a drop first.
drop function if exists public.check_in_device(uuid, integer, integer);
-- Records that the caller's install just synced, with its versions, and returns when rows were last
-- lost or rolled back: null if never.
create function public.check_in_device(device_id uuid, version_code integer, schema_version integer)
returns timestamptz
language plpgsql
security definer
set search_path = ''
as $$
declare
    uid uuid := auth.uid();
    device_cap constant integer := 20;
begin
    if uid is null then
        raise exception 'not signed in' using errcode = '42501';
    end if;
    if check_in_device.device_id is null
       or check_in_device.version_code is null or check_in_device.version_code not between 1 and 2100000000
       or check_in_device.schema_version is null or check_in_device.schema_version not between 1 and 10000 then
        raise exception 'check_in_device: device id, version code and schema version are required' using errcode = '22023';
    end if;
    insert into public.devices as d (user_id, device_id, version_code, schema_version, last_synced_at)
    values (uid, check_in_device.device_id, check_in_device.version_code, check_in_device.schema_version, now())
    -- The constraint, not a column list: device_id is also a parameter name here.
    on conflict on constraint devices_pkey do update
        set version_code = excluded.version_code,
            schema_version = excluded.schema_version,
            last_synced_at = excluded.last_synced_at;
    delete from public.devices d
    where d.user_id = uid
      and d.device_id not in (
          select k.device_id from public.devices k
          where k.user_id = uid
          order by k.last_synced_at desc, k.device_id
          limit device_cap);
    return (select max(r.restored_at) from public.backup_restores r);
end;
$$;

revoke all on function public.check_in_device(uuid, integer, integer) from public, anon;
grant execute on function public.check_in_device(uuid, integer, integer) to authenticated;
