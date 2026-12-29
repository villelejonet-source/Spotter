import type { FormEvent, ReactElement } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { NewPasswordForm } from "./new-password-form";

// There's no DOM in these tests: state lives here, and each render() reads it as React would.
const hooks = vi.hoisted(() => ({ state: [] as unknown[], next: 0 }));
vi.mock("react", async (original) => ({
  ...(await original<typeof import("react")>()),
  useState: (initial: unknown) => {
    const i = hooks.next++;
    if (i >= hooks.state.length) hooks.state.push(initial);
    return [hooks.state[i], (value: unknown) => (hooks.state[i] = value)];
  },
}));

const auth = vi.hoisted(() => ({ updateUser: vi.fn(), reauthenticate: vi.fn() }));
vi.mock("./auth-ui", () => ({
  useAuthForm: () => ({
    busy: false,
    error: null,
    setError: vi.fn(),
    run: async (call: () => Promise<string | null>) => (await call()) == null,
    supabase: { auth },
  }),
}));

const PASSWORD = "correct horse battery";
const onDone = vi.fn();

function render() {
  hooks.next = 0;
  return NewPasswordForm({ submitLabel: "Save", onDone }) as ReactElement<{ onSubmit: (e: FormEvent) => Promise<void> }>;
}
const submit = () => render().props.onSubmit({ preventDefault() {} } as FormEvent);

describe("NewPasswordForm", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    hooks.state = [PASSWORD, PASSWORD, null]; // password, repeated password, emailed code
    auth.reauthenticate.mockResolvedValue({ error: null });
  });

  it("asks for the emailed code before saying the password is saved", async () => {
    auth.updateUser.mockResolvedValueOnce({ error: { code: "reauthentication_needed" } });
    await submit();
    expect(auth.reauthenticate).toHaveBeenCalled();
    expect(onDone).not.toHaveBeenCalled();
    expect(hooks.state).toEqual([PASSWORD, PASSWORD, ""]); // kept, with the code field open

    hooks.state[2] = "123 456";
    auth.updateUser.mockResolvedValueOnce({ error: null });
    await submit();
    expect(auth.updateUser).toHaveBeenLastCalledWith({ password: PASSWORD, nonce: "123456" });
    expect(onDone).toHaveBeenCalledOnce();
  });
});
