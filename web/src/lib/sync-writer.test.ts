import { readdirSync, readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, it } from "vitest";
import {
  mergeDraft,
  deleteWorkoutRows,
  activatePlanRows,
  bodyWeightSchema,
  customExerciseSchema,
  dayDraftSchema,
  exerciseDraftSchema,
  planWeeksAhead,
  takenDays,
  profileSchema,
  scheduledPayload,
  syncIdSchema,
  CHANGED_ELSEWHERE,
  planConflict,
  planVersions,
  bodyWeightPayload,
  customExercisePayload,
  newCustomExerciseId,
  profilePayload,
  deletePlanRows,
  diffPlan,
  newSyncId,
  orderForPush,
  planDayPayload,
  planDraftSchema,
  planExercisePayload,
  planPayload,
  stamp,
  type ExerciseDraft,
  type PlanDraft,
  type StoredPlan,
} from "./sync-writer";

// The Room schema the phone runs; the newest exported version wins.
function roomColumns(table: string, keepsId = false): { name: string; notNull: boolean }[] {
  const dir = resolve(__dirname, "../../../core/data/schemas/com.viktorolsson.spotter.core.data.db.SpotterDatabase");
  const latest = Math.max(...readdirSync(dir).map((f) => parseInt(f)));
  const schema = JSON.parse(readFileSync(resolve(dir, `${latest}.json`), "utf8"));
  const entity = schema.database.entities.find((e: { tableName: string }) => e.tableName === table);
  return entity.fields
    .filter((f: { columnName: string }) => !["syncId", "updatedAt", ...(keepsId ? [] : ["id"])].includes(f.columnName))
    .map((f: { columnName: string; notNull?: boolean }) => ({ name: f.columnName, notNull: !!f.notNull }));
}

const exercise: ExerciseDraft = {
  sync_id: newSyncId(),
  exercise_id: "barbell-bench-press",
  sets: 3,
  rep_min: 6,
  rep_max: 10,
  target_rir: 2,
  rest_seconds: 120,
  progression_rule: "DOUBLE_PROGRESSION",
  superset_group: null,
  starting_weight_kg: null,
  training_max_kg: null,
  cycle_week: 1,
  is_wave: false,
};

describe("payloads match the Room entities", () => {
  it.each([
    ["plan", planPayload({ name: "P", split_type: "FULL_BODY", goal: "STRENGTH", created_at: 1, is_active: true })],
    ["plan_day", planDayPayload(newSyncId(), 0, "Day A")],
    ["plan_exercise", planExercisePayload(newSyncId(), 0, exercise)],
    [
      "exercise",
      customExercisePayload(newCustomExerciseId(), {
        name: "Band pull-apart",
        primary: ["REAR_DELTS"],
        secondary: ["UPPER_BACK"],
        pattern: "REAR_DELT_FLY",
        equipment: ["RESISTANCE_BAND"],
        unilateral: false,
        instructions: null,
      }),
    ],
    [
      "user_profile",
      profilePayload({
        sex: "FEMALE",
        height_cm: 170,
        birth_date_epoch_day: 11000,
        body_weight_kg: 65,
        units: "KG",
        experience: "NEW",
        goal: "STRENGTH",
        days_per_week: 3,
        session_length_minutes: 45,
        equipment: [],
        focus_areas: [],
        limitations: [],
        show_levels: true,
      }),
    ],
    ["body_weight_entry", bodyWeightPayload(20000, 70)],
    ["scheduled_session", scheduledPayload({ epoch_day: 20750, plan_day_id: newSyncId(), notes: null })],
  ])("%s", (table, payload) => {
    // Custom exercises and the profile keep their own id column (LocalSyncStore.keepsLocalId).
    const columns = roomColumns(table, table === "exercise" || table === "user_profile");
    expect(Object.keys(payload).sort()).toEqual(columns.map((c) => c.name).sort());
    for (const c of columns.filter((c) => c.notNull)) {
      expect(payload[c.name as keyof typeof payload], c.name).not.toBeNull();
    }
  });
});

describe("custom exercise payload", () => {
  it("drops secondary muscles that are also primary and derives mechanics like the app", () => {
    const p = customExercisePayload("custom-x", {
      name: "Landmine press",
      primary: ["FRONT_DELTS"],
      secondary: ["FRONT_DELTS", "TRICEPS"],
      pattern: "VERTICAL_PUSH",
      equipment: ["LANDMINE", "BARBELL"],
      unilateral: true,
      instructions: "",
    });
    expect(p).toMatchObject({ secondaryMuscles: "TRICEPS", mechanics: "COMPOUND", equipment: "LANDMINE,BARBELL", unilateral: 1, instructions: null });
  });
});

describe("newSyncId", () => {
  it("looks like the phone's ids", () => {
    expect(newSyncId()).toMatch(/^[0-9a-f]{32}$/);
  });
});

describe("stamp", () => {
  it("moves past a stored value from a clock that runs ahead", () => {
    expect(stamp(100, 50)).toBe(100);
    expect(stamp(100, 200)).toBe(201);
  });
});

const draft = (): PlanDraft => ({
  sync_id: newSyncId(),
  name: "Upper / lower",
  split_type: "UPPER_LOWER",
  goal: "HYPERTROPHY",
  days: [
    { sync_id: newSyncId(), name: "Upper", exercises: [exercise] },
    { sync_id: newSyncId(), name: "Lower", exercises: [{ ...exercise, sync_id: newSyncId(), exercise_id: "back-squat" }] },
  ],
});

/** What the views would return after [d] was saved at [at]. */
function stored(d: PlanDraft, at: number, active = true): StoredPlan {
  return {
    sync_id: d.sync_id,
    name: d.name,
    split_type: d.split_type,
    goal: d.goal,
    created_at: at,
    is_active: active,
    updated_at: at,
    days: d.days.map((day, i) => ({
      sync_id: day.sync_id,
      plan_id: d.sync_id,
      position: i,
      name: day.name,
      updated_at: at,
      exercises: day.exercises.map((e, j) => ({ ...e, plan_day_id: day.sync_id, position: j, updated_at: at })),
    })),
  };
}

describe("diffPlan", () => {
  it("writes every row of a new plan", () => {
    const rows = diffPlan(null, draft(), 1000, true);
    expect(rows.map((r) => r.table_name)).toEqual(["plan", "plan_day", "plan_exercise", "plan_day", "plan_exercise"]);
    expect(rows[0].payload).toMatchObject({ isActive: 1, createdAt: 1000 });
  });

  it("sends nothing when nothing changed", () => {
    const d = draft();
    expect(diffPlan(stored(d, 1000), d, 2000, true)).toEqual([]);
  });

  it("sends only the changed exercise and tombstones a removed day with its exercises", () => {
    const d = draft();
    const edited: PlanDraft = { ...d, days: [{ ...d.days[0], exercises: [{ ...exercise, sets: 4 }] }] };
    const rows = diffPlan(stored(d, 1000), edited, 2000, true);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toMatchObject({ table_name: "plan_exercise", sync_id: exercise.sync_id, deleted_at: null });
    expect(rows[0].payload).toMatchObject({ sets: 4 });
    const dead = rows.filter((r) => r.deleted_at != null);
    expect(dead.map((r) => r.sync_id).sort()).toEqual([d.days[1].sync_id, d.days[1].exercises[0].sync_id].sort());
    expect(dead.every((r) => r.payload === null)).toBe(true);
  });

  it("keeps a 5/3/1 lift's training max and week when something else on it changes", () => {
    const d = draft();
    const five31 = { ...exercise, progression_rule: "LINEAR" as const, training_max_kg: 100, cycle_week: 3 };
    const before: PlanDraft = { ...d, days: [{ ...d.days[0], exercises: [five31] }, d.days[1]] };
    const rows = diffPlan(stored(before, 1000), { ...before, days: [{ ...before.days[0], exercises: [{ ...five31, rest_seconds: 240 }] }, d.days[1]] }, 2000, true);
    expect(rows).toHaveLength(1);
    expect(rows[0].payload).toMatchObject({ trainingMaxKg: 100, cycleWeek: 3, restSeconds: 240, progressionRule: "LINEAR", isWave: 0 });
    expect(planExercisePayload("d", 0, { ...five31, is_wave: true })).toMatchObject({ trainingMaxKg: 100, isWave: 1 });
  });

  it("rejects a 5/3/1 week outside 1–4", () => {
    expect(exerciseDraftSchema.safeParse({ ...exercise, training_max_kg: 100, cycle_week: 5 }).success).toBe(false);
  });

  it("re-positions on reorder", () => {
    const d = draft();
    const rows = diffPlan(stored(d, 1000), { ...d, days: [d.days[1], d.days[0]] }, 2000, true);
    expect(rows.map((r) => [r.sync_id, r.payload?.position])).toEqual([
      [d.days[1].sync_id, 0],
      [d.days[0].sync_id, 1],
    ]);
  });
});

describe("deletePlanRows", () => {
  it("tombstones children before the plan", () => {
    const rows = deletePlanRows(stored(draft(), 1000), 2000);
    expect(rows.map((r) => r.table_name)).toEqual(["plan_exercise", "plan_exercise", "plan_day", "plan_day", "plan"]);
    expect(rows.every((r) => r.deleted_at === 2000 && r.payload === null)).toBe(true);
  });
});

describe("activatePlanRows", () => {
  it("only touches plans whose flag changes", () => {
    const a = stored(draft(), 1000, true);
    const b = stored(draft(), 1000, false);
    const rows = activatePlanRows([a, b], b.sync_id, 2000);
    expect(rows.map((r) => [r.sync_id, r.payload?.isActive])).toEqual([
      [a.sync_id, 0],
      [b.sync_id, 1],
    ]);
  });
});

describe("orderForPush", () => {
  it("puts parents first for upserts and children first for deletes", () => {
    const d = draft();
    const rows = orderForPush([...deletePlanRows(stored(d, 1), 2), ...diffPlan(null, draft(), 3, false)].reverse());
    const live = rows.filter((r) => !r.deleted_at).map((r) => r.table_name);
    expect(live[0]).toBe("plan");
    expect(rows.at(-1)?.table_name).toBe("plan");
  });
});

describe("planDraftSchema", () => {
  it("rejects an inverted rep range and bad ids", () => {
    const d = draft();
    d.days[0].exercises[0] = { ...exercise, rep_min: 12, rep_max: 8 };
    expect(planDraftSchema.safeParse(d).success).toBe(false);
    expect(planDraftSchema.safeParse({ ...draft(), sync_id: "nope" }).success).toBe(false);
    expect(planDraftSchema.safeParse(draft()).success).toBe(true);
  });
});

/** The first message a failed parse would show. */
function firstIssue(result: { success: boolean; error?: { issues: { message: string }[] } }): string | undefined {
  return result.success ? undefined : result.error?.issues[0]?.message;
}

describe("validation messages are in the user's words", () => {
  it("names the plan, day and exercise that lack a name", () => {
    expect(firstIssue(planDraftSchema.safeParse({ ...draft(), name: "   " }))).toBe("Give the plan a name.");
    expect(firstIssue(planDraftSchema.safeParse({ ...draft(), name: "x".repeat(81) }))).toBe("Keep the plan name under 80 characters.");
    expect(firstIssue(dayDraftSchema.safeParse({ sync_id: newSyncId(), name: "", exercises: [] }))).toBe("Give the day a name.");
    expect(firstIssue(dayDraftSchema.safeParse({ sync_id: newSyncId(), name: "x".repeat(61), exercises: [] }))).toBe("Keep the day name under 60 characters.");
    expect(firstIssue(exerciseDraftSchema.safeParse({ ...exercise, exercise_id: "" }))).toBe("Pick an exercise.");
    expect(firstIssue(planDraftSchema.safeParse({ ...draft(), days: [] }))).toBe("Add at least one day.");
  });

  it("names a custom exercise that lacks a name or a primary muscle", () => {
    const valid = { name: "Band pull-apart", primary: ["REAR_DELTS"], secondary: [], pattern: "REAR_DELT_FLY", equipment: [], unilateral: false, instructions: null };
    expect(customExerciseSchema.safeParse(valid).success).toBe(true);
    expect(firstIssue(customExerciseSchema.safeParse({ ...valid, name: " " }))).toBe("Give the exercise a name.");
    expect(firstIssue(customExerciseSchema.safeParse({ ...valid, name: "x".repeat(61) }))).toBe("Keep the exercise name under 60 characters.");
    expect(firstIssue(customExerciseSchema.safeParse({ ...valid, primary: [] }))).toBe("Pick at least one primary muscle.");
  });

  it("words numeric limits and wrong types plainly", () => {
    expect(firstIssue(exerciseDraftSchema.safeParse({ ...exercise, sets: 0 }))).toBe("Use 1 to 20 sets.");
    expect(firstIssue(exerciseDraftSchema.safeParse({ ...exercise, sets: 2.5 }))).toBe("Use 1 to 20 sets.");
    expect(firstIssue(exerciseDraftSchema.safeParse({ ...exercise, sets: "3" }))).toBe("Use 1 to 20 sets.");
    expect(firstIssue(exerciseDraftSchema.safeParse({ ...exercise, rest_seconds: 901 }))).toBe("Use a rest from 0 to 15 minutes.");
    expect(firstIssue(exerciseDraftSchema.safeParse({ ...exercise, starting_weight_kg: -1 }))).toBe("Use a starting weight from 0 to 1000 kg.");
    expect(firstIssue(bodyWeightSchema.safeParse({ epoch_day: -1, weight_kg: 70 }))).toBe("Pick a valid date.");
    const profile = { sex: "FEMALE", height_cm: 170, birth_date_epoch_day: 11000, body_weight_kg: 60, units: "KG", experience: "NEW", goal: "STRENGTH", days_per_week: 3, session_length_minutes: 45, equipment: [], focus_areas: [], limitations: [], show_levels: true };
    expect(firstIssue(profileSchema.safeParse({ ...profile, days_per_week: 9 }))).toBe("Pick how many days a week you train.");
    expect(firstIssue(profileSchema.safeParse({ ...profile, session_length_minutes: 7 }))).toBe("Pick a session length.");
    expect(firstIssue(profileSchema.safeParse({ ...profile, birth_date_epoch_day: 99_999 }))).toBe("Enter a valid birth date.");
    expect(firstIssue(profileSchema.safeParse({ ...profile, height_cm: 90 }))).toBe("Enter a height between 100 and 250 cm.");
  });

  it("never falls back to zod's default wording for a name", () => {
    for (const message of [firstIssue(planDraftSchema.safeParse({ ...draft(), name: "" })), firstIssue(customExerciseSchema.safeParse({ name: "" }))]) {
      expect(message).not.toMatch(/Too small|expected string|>=1/);
    }
  });
});

describe("body weight range matches the app (30–300 kg)", () => {
  it.each([29.9, 300.1, 0, -5])("rejects %s kg", (kg) => {
    expect(firstIssue(bodyWeightSchema.safeParse({ epoch_day: 20000, weight_kg: kg }))).toBe("Enter a body weight between 30 and 300 kg.");
  });

  it("accepts the bounds", () => {
    expect(bodyWeightSchema.safeParse({ epoch_day: 20000, weight_kg: 30 }).success).toBe(true);
    expect(bodyWeightSchema.safeParse({ epoch_day: 20000, weight_kg: 300 }).success).toBe(true);
  });

  it("applies the same range to the profile", () => {
    const profile = { sex: "FEMALE", height_cm: 170, birth_date_epoch_day: 11000, body_weight_kg: 29, units: "KG", experience: "NEW", goal: "STRENGTH", days_per_week: 3, session_length_minutes: 45, equipment: [], focus_areas: [], limitations: [], show_levels: true };
    expect(firstIssue(profileSchema.safeParse(profile))).toBe("Enter a body weight between 30 and 300 kg.");
    expect(profileSchema.safeParse({ ...profile, body_weight_kg: 30 }).success).toBe(true);
  });
});

describe("syncIdSchema", () => {
  it("accepts the phone's ids and refuses anything else", () => {
    expect(syncIdSchema.safeParse(newSyncId()).success).toBe(true);
    for (const bad of ["", "nope", newSyncId().toUpperCase(), `${newSyncId()}0`, "user-profile", "custom-abc", "../x", "' or 1=1"]) {
      expect(syncIdSchema.safeParse(bad).success, bad).toBe(false);
    }
  });
});

describe("planConflict", () => {
  it("allows saving over the version the editor loaded", () => {
    const d = draft();
    const current = stored(d, 1000);
    expect(planConflict(current, { ...d, name: "Renamed" }, planVersions(current), new Set())).toBeNull();
  });

  it("refuses when the phone changed a row since loading", () => {
    const d = draft();
    const loaded = stored(d, 1000);
    const now = stored(d, 1000);
    now.days[0].exercises[0].updated_at = 2000; // edited on the phone
    expect(planConflict(now, { ...d, name: "Renamed" }, planVersions(loaded), new Set())).toBe(CHANGED_ELSEWHERE);
  });

  it("refuses to bring back a row the phone deleted", () => {
    const d = draft();
    const loaded = stored(d, 1000);
    const now = stored({ ...d, days: [d.days[0]] }, 1000); // phone removed the second day
    expect(planConflict(now, d, planVersions(loaded), new Set())).toBe(CHANGED_ELSEWHERE);
  });

  it("refuses to remove a row the phone changed", () => {
    const d = draft();
    const loaded = stored(d, 1000);
    const now = stored(d, 1000);
    now.days[1].updated_at = 2000;
    expect(planConflict(now, { ...d, days: [d.days[0]] }, planVersions(loaded), new Set())).toBe(CHANGED_ELSEWHERE);
  });

  it("refuses new rows whose ids already exist elsewhere, and duplicates", () => {
    const d = draft();
    const foreign = newSyncId();
    const withForeign: PlanDraft = { ...d, days: [...d.days, { sync_id: foreign, name: "Stolen", exercises: [] }] };
    expect(planConflict(null, withForeign, {}, new Set([foreign]))).toMatch(/belongs elsewhere/);
    const dup: PlanDraft = { ...d, days: [d.days[0], d.days[0]] };
    expect(planConflict(null, dup, {}, new Set())).toMatch(/duplicated/);
  });

  it("allows a brand-new plan", () => {
    expect(planConflict(null, draft(), {}, new Set())).toBeNull();
  });
});

describe("takenDays", () => {
  // Planning weeks ahead after training today used to put the next plan day on today too.
  it("counts days already trained, in the display time zone, as well as planned ones", () => {
    const monday = 20752; // 2026-10-26
    // 23:30 in Stockholm on Monday is 22:30 UTC the same day; 00:30 on Tuesday is Monday 23:30 UTC.
    const trainedMondayEvening = Date.UTC(2026, 9, 26, 22, 30);
    const trainedTuesdayEarly = Date.UTC(2026, 9, 26, 23, 30);
    const taken = takenDays([{ epoch_day: monday + 3 }], [{ started_at: trainedMondayEvening }, { started_at: trainedTuesdayEarly }]);
    expect([...taken].sort()).toEqual([monday, monday + 1, monday + 3]);
  });
});

describe("planWeeksAhead", () => {
  // 2026-10-26 is a Monday: epoch day 20752.
  const monday = 20752;

  it("puts the plan's days on the chosen weekdays, continuing the rotation", () => {
    const out = planWeeksAhead({ fromDay: monday, weeks: 2, weekdays: [0, 2, 4], dayIds: ["a", "b"], nextDayIndex: 1, taken: new Set() });
    expect(out.map((o) => [o.epoch_day - monday, o.plan_day_id])).toEqual([
      [0, "b"], [2, "a"], [4, "b"], [7, "a"], [9, "b"], [11, "a"],
    ]);
  });

  it("skips dates that already have a workout without using up a day", () => {
    const out = planWeeksAhead({ fromDay: monday, weeks: 1, weekdays: [0, 2], dayIds: ["a", "b"], nextDayIndex: 0, taken: new Set([monday]) });
    expect(out).toEqual([{ epoch_day: monday + 2, plan_day_id: "a" }]);
  });

  it("does nothing without days or weekdays", () => {
    expect(planWeeksAhead({ fromDay: monday, weeks: 4, weekdays: [], dayIds: ["a"], nextDayIndex: 0, taken: new Set() })).toEqual([]);
  });
});

describe("deleteWorkoutRows", () => {
  const v = (sync_id: string, updated_at: number) => ({ sync_id, updated_at });
  const workout = {
    session: { ...v("s1", 500), ended_at: 400 },
    exercises: [v("e1", 510), v("e2", 520)],
    sets: [v("set1", 530), v("set2", 540), v("set3", 9_000)],
    records: [v("pr1", 550)],
    scheduled: [{ sync_id: "sch1", epoch_day: 20750, plan_day_id: "day1", notes: "Heavy", session_id: "s1", updated_at: 600 }],
  };
  const rows = deleteWorkoutRows(workout, 1_000);
  const byId = new Map(rows.map((r) => [r.sync_id, r]));

  it("deletes the workout, its exercises, its sets and its records", () => {
    for (const [id, table] of [["s1", "workout_session"], ["e1", "session_exercise"], ["e2", "session_exercise"], ["set1", "set_entry"], ["set2", "set_entry"], ["set3", "set_entry"], ["pr1", "personal_record"]]) {
      const row = byId.get(id);
      expect(row?.table_name, id).toBe(table);
      expect(row?.payload, id).toBeNull();
      expect(row?.deleted_at, id).toBe(row?.updated_at);
    }
  });

  it("stamps every row newer than the version read, even one stamped ahead of this clock", () => {
    for (const r of rows) expect(r.updated_at).toBeGreaterThanOrEqual(1_000);
    expect(byId.get("set3")!.updated_at).toBeGreaterThan(9_000);
  });

  it("keeps the scheduled day and only unlinks it", () => {
    const sch = byId.get("sch1")!;
    expect(sch.table_name).toBe("scheduled_session");
    expect(sch.deleted_at).toBeNull();
    expect(sch.payload).toEqual({ date: 20750, planDayId: "day1", notes: "Heavy", sessionId: null });
    expect(sch.updated_at).toBeGreaterThan(600);
  });

  it("sends the unlink first, then deletions children before parents", () => {
    const order = orderForPush(rows).map((r) => r.table_name);
    expect(order[0]).toBe("scheduled_session");
    expect(order.lastIndexOf("set_entry")).toBeLessThan(order.indexOf("session_exercise"));
    expect(order.lastIndexOf("session_exercise")).toBeLessThan(order.indexOf("workout_session"));
  });
});

describe("mergeDraft", () => {
  const base = { goal: "HYPERTROPHY", body_weight_kg: 80, equipment: ["BARBELL"] };

  // The profile page's weight log also saves the profile (the newest weight). The form used to
  // keep its own, older weight and save it back over the new one.
  it("takes newer values for fields the form didn't change, and keeps the ones it did", () => {
    const edited = { ...base, goal: "STRENGTH" };
    const latest = { ...base, body_weight_kg: 81 };
    expect(mergeDraft(edited, base, latest)).toEqual({ goal: "STRENGTH", body_weight_kg: 81, equipment: ["BARBELL"] });
  });

  it("keeps an edit to a field that also changed elsewhere, and compares lists by value", () => {
    const edited = { ...base, body_weight_kg: 79, equipment: ["BARBELL"] };
    const latest = { ...base, body_weight_kg: 81, equipment: ["BARBELL", "DUMBBELL"] };
    expect(mergeDraft(edited, base, latest)).toEqual({ goal: "HYPERTROPHY", body_weight_kg: 79, equipment: ["BARBELL", "DUMBBELL"] });
  });
});
