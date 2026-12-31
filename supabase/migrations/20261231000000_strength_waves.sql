-- The Strength program (app database version 13): whether a plan exercise with a training max runs
-- its wave instead of 5/3/1. Older apps don't send it, so it reads as false.
-- The view only gains a column, at the end, as create or replace view requires.

create or replace view public.v_plan_exercise with (security_invoker = true) as
select
    user_id,
    sync_id,
    payload->>'planDayId'                        as plan_day_id,
    payload->>'exerciseId'                       as exercise_id,
    (payload->>'position')::integer              as position,
    (payload->>'sets')::integer                  as sets,
    (payload->>'repMin')::integer                as rep_min,
    (payload->>'repMax')::integer                as rep_max,
    (payload->>'targetRir')::integer             as target_rir,
    (payload->>'restSeconds')::integer           as rest_seconds,
    payload->>'progressionRule'                  as progression_rule,
    (payload->>'supersetGroup')::integer         as superset_group,
    (payload->>'startingWeightKg')::double precision as starting_weight_kg,
    updated_at,
    (payload->>'trainingMaxKg')::double precision as training_max_kg,
    coalesce((payload->>'cycleWeek')::integer, 1) as cycle_week,
    coalesce((payload->>'isWave')::integer = 1 and payload->>'trainingMaxKg' is not null, false) as is_wave
from public.sync_rows
where table_name = 'plan_exercise' and deleted_at is null;
