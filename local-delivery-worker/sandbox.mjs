import path from "node:path";

/**
 * Resolves a relative file path strictly inside `workspaceRoot`.
 * Throws an Error on any path traversal, absolute path outside root, or null byte.
 */
export function resolveSafeWorkspacePath(workspaceRoot, relativePath) {
  if (!workspaceRoot || typeof workspaceRoot !== "string") {
    throw new Error("workspaceRoot is required");
  }
  if (!relativePath || typeof relativePath !== "string" || relativePath.includes("\0")) {
    throw new Error("Invalid relativePath");
  }
  const trimmed = relativePath.trim().replace(/^[/\\]+/, "");
  if (!trimmed || /^[a-zA-Z]:/.test(trimmed)) {
    throw new Error(`Absolute or drive-prefixed path is forbidden: ${relativePath}`);
  }

  const rootResolved = path.resolve(workspaceRoot);
  const targetResolved = path.resolve(rootResolved, trimmed);
  const rel = path.relative(rootResolved, targetResolved);

  if (rel.startsWith("..") || path.isAbsolute(rel)) {
    throw new Error(`Path traversal blocked: ${relativePath}`);
  }
  return targetResolved;
}

const ALLOWED_BINARIES = new Set([
  "mvn", "mvnw", "java", "javac", "gradle",
  "node", "npm", "npx", "pnpm",
  "python", "python3", "py", "pytest", "pip",
  "git", "docker"
]);

const FORBIDDEN_PATTERNS = [
  /(?:^|[\s;&|])(?:rm\s+-rf|del\s+\/[sfq]|rmdir\s+\/s|format\b|shutdown\b|reboot\b|reg\s+(?:add|delete)|net\s+user|icacls\b|takeown\b)/i,
  /(?:powershell|pwsh|cmd\.exe|bash\s+-c|sh\s+-c)\b/i,
  /\.\.[/\\]/,
  /[a-zA-Z]:[/\\](?:Windows|Users|Program Files)/i,
  /(?:curl|wget|Invoke-WebRequest|iwr)\b/i,
  /(?:TELEGRAM_BOT_TOKEN|LLM_API_KEY|ADMIN_PASSWORD|MYSQL_PASSWORD)/i
];

/**
 * Validates that a shell command is safe to run strictly inside the project workspace.
 */
export function validateSafeCommand(command) {
  if (!command || typeof command !== "string" || command.trim().length === 0) {
    throw new Error("Empty command");
  }
  const cmd = command.trim();
  if (cmd.length > 400) {
    throw new Error("Command too long");
  }
  for (const rx of FORBIDDEN_PATTERNS) {
    if (rx.test(cmd)) {
      throw new Error(`Blocked unsafe command pattern: ${cmd}`);
    }
  }
  // Check first token (binary name)
  const firstToken = cmd.split(/\s+/)[0].replace(/^["']|["']$/g, "");
  const binName = path.basename(firstToken).replace(/\.(exe|cmd|bat)$/i, "").toLowerCase();
  if (!ALLOWED_BINARIES.has(binName)) {
    throw new Error(`Command binary '${binName}' is not in the sandbox allowlist`);
  }
  return cmd;
}
