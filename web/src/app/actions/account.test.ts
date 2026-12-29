import { describe, expect, it, vi } from "vitest";
import { signOut } from "./account";

const auth = vi.hoisted(() => ({ signOut: vi.fn(async () => ({ error: null })) }));
vi.mock("@/lib/supabase/server", () => ({ createClient: async () => ({ auth }), requireUser: vi.fn() }));
vi.mock("next/headers", () => ({ cookies: async () => ({ delete: vi.fn() }) }));
vi.mock("next/navigation", () => ({ redirect: vi.fn() }));

describe("signOut", () => {
  it("ends this browser's session only, so the phone keeps backing up", async () => {
    await signOut();
    expect(auth.signOut).toHaveBeenCalledWith({ scope: "local" });
  });
});
