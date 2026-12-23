import test from "node:test";
import assert from "node:assert/strict";
import path from "node:path";
import { resolveSafeWorkspacePath, validateSafeCommand } from "./sandbox.mjs";

const ROOT = path.resolve("workspaces/vlance-95096");

test("resolveSafeWorkspacePath allows normal nested relative files", () => {
  const p = resolveSafeWorkspacePath(ROOT, "src/main/App.java");
  assert.equal(p, path.resolve(ROOT, "src/main/App.java"));
});

test("resolveSafeWorkspacePath blocks parent directory traversal", () => {
  assert.throws(() => resolveSafeWorkspacePath(ROOT, "../../etc/passwd"), /Path traversal blocked/);
  assert.throws(() => resolveSafeWorkspacePath(ROOT, "src/../../../.env"), /Path traversal blocked/);
});

test("resolveSafeWorkspacePath blocks Windows drive-prefixed paths", () => {
  assert.throws(() => resolveSafeWorkspacePath(ROOT, "C:\\Windows\\System32\\cmd.exe"), /forbidden/i);
});

test("validateSafeCommand allows standard dev/test commands", () => {
  assert.equal(validateSafeCommand("mvn test"), "mvn test");
  assert.equal(validateSafeCommand("python -m pytest"), "python -m pytest");
  assert.equal(validateSafeCommand("npm run build"), "npm run build");
});

test("validateSafeCommand blocks destructive or system commands", () => {
  assert.throws(() => validateSafeCommand("rm -rf /"), /Blocked|not in the sandbox/);
  assert.throws(() => validateSafeCommand("powershell -Command Get-Process"), /Blocked/);
  assert.throws(() => validateSafeCommand("curl https://evil.example"), /Blocked/);
  assert.throws(() => validateSafeCommand("python ../../escape.py"), /Blocked/);
  assert.throws(() => validateSafeCommand("whoami"), /not in the sandbox/);
});
