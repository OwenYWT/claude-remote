import { spawn, ChildProcess } from "node:child_process";
import { randomUUID } from "node:crypto";
import { EventEmitter } from "node:events";
import { createInterface } from "node:readline";
import { homedir } from "node:os";
import { join } from "node:path";
import { readdirSync, readFileSync, statSync, existsSync } from "node:fs";
import type {
  SessionStatus,
  SessionInfo,
  OutputEvent,
  TokenUsage,
} from "./types.js";
import type { FileStore } from "./persistence/file-store.js";
import type { PersistedSession } from "./persistence/types.js";

interface ManagedSession {
  id: string;
  cwd: string;
  status: SessionStatus;
  createdAt: number;
  updatedAt: number;
  process: ChildProcess | null;
  outputBuffer: OutputEvent[];
  /** Tracks how many lines we've already read from the JSONL conversation file */
  jsonlLinesRead: number;
  tokenUsage: TokenUsage;
  lastQuery: string | null;
}

/**
 * Claude Code stream-json output format (from `claude -p --verbose --output-format stream-json`):
 *
 *   {"type":"system","subtype":"init","session_id":"...","tools":[...],...}
 *   {"type":"assistant","message":{"content":[{"type":"text","text":"..."}],...},"session_id":"..."}
 *   {"type":"result","subtype":"success","result":"...","session_id":"..."}
 *
 * Each line is a complete JSON object.
 */

/**
 * Manages Claude Code child processes in headless stream-json mode.
 *
 * Each prompt is a separate `claude -p` invocation. Multi-turn is achieved
 * by passing `--resume <session-id>` on subsequent prompts.
 *
 * Events:
 *   "output"  (sessionId, OutputEvent)
 *   "status"  (sessionId, SessionStatus)
 *   "exit"    (sessionId, code)
 */
export class ClaudeManager extends EventEmitter {
  private sessions = new Map<string, ManagedSession>();
  private persistTimer: ReturnType<typeof setTimeout> | null = null;
  private dirtySessionIds = new Set<string>();

  constructor(
    private readonly store: FileStore,
    private readonly outputBufferSize = 500
  ) {
    super();
    this.restoreSessions();
  }

  createSession(cwd: string, initialPrompt?: string): SessionInfo {
    const id = randomUUID();
    const now = Date.now();
    // Expand ~ to home directory (Node spawn doesn't do shell expansion)
    const resolvedCwd = cwd.startsWith("~")
      ? cwd.replace(/^~/, homedir())
      : cwd;

    const session: ManagedSession = {
      id,
      cwd: resolvedCwd,
      status: "idle",
      createdAt: now,
      updatedAt: now,
      process: null,
      outputBuffer: [],
      jsonlLinesRead: 0,
      tokenUsage: emptyTokenUsage(),
      lastQuery: null,
    };

    this.sessions.set(id, session);
    this.persistSession(session);

    if (initialPrompt) {
      this.pushOutput(session, {
        type: "user",
        content: initialPrompt,
        timestamp: Date.now(),
      });
      this.runPrompt(session, initialPrompt, false);
    }

    return this.toInfo(session);
  }

  sendPrompt(sessionId: string, prompt: string): void {
    const session = this.sessions.get(sessionId);
    if (!session) {
      throw new Error(`Session ${sessionId} not found`);
    }
    // Only block if WE own a running child process
    if (session.process && session.status === "running") {
      throw new Error(`Session ${sessionId} is already running`);
    }
    // Show what the user sent
    this.pushOutput(session, {
      type: "user",
      content: prompt,
      timestamp: Date.now(),
    });
    this.runPrompt(session, prompt, true);
  }

  removeSession(sessionId: string): boolean {
    const session = this.sessions.get(sessionId);
    if (!session) return false;
    if (session.process) {
      session.process.kill("SIGTERM");
    }
    this.sessions.delete(sessionId);
    this.store.removeSession(sessionId);
    return true;
  }

  stopSession(sessionId: string): void {
    const session = this.sessions.get(sessionId);
    if (!session?.process) return;

    session.process.kill("SIGTERM");
    setTimeout(() => {
      if (session.process?.exitCode === null) {
        session.process.kill("SIGKILL");
      }
    }, 5000);
  }

  getSession(sessionId: string): SessionInfo | undefined {
    const s = this.sessions.get(sessionId);
    return s ? this.toInfo(s) : undefined;
  }

  listSessions(): SessionInfo[] {
    return Array.from(this.sessions.values()).map((s) => this.toInfo(s));
  }

  getOutputBuffer(sessionId: string): OutputEvent[] {
    return this.sessions.get(sessionId)?.outputBuffer ?? [];
  }

  setSessionStatus(sessionId: string, status: SessionStatus): void {
    this.setStatus(sessionId, status);
  }

  /**
   * Immediately flush any dirty sessions to disk (e.g. before shutdown).
   */
  flushNow(): void {
    if (this.persistTimer) {
      clearTimeout(this.persistTimer);
    }
    this.flushDirtySessions();
  }

  /**
   * Register an external session discovered via hooks.
   * Returns true if the session was newly created, false if it already existed.
   */
  registerExternalSession(sessionId: string, cwd?: string): boolean {
    if (this.sessions.has(sessionId)) {
      return false;
    }

    const now = Date.now();
    const session: ManagedSession = {
      id: sessionId,
      cwd: cwd ?? "unknown",
      status: "running",
      createdAt: now,
      updatedAt: now,
      process: null, // external — not managed by us
      outputBuffer: [],
      jsonlLinesRead: 0,
      tokenUsage: emptyTokenUsage(),
      lastQuery: null,
    };

    this.sessions.set(sessionId, session);
    this.persistSession(session);

    // Load existing conversation from JSONL file
    this.syncJsonl(session);

    return true;
  }

  /**
   * Push an output event to an external session's buffer (from hooks).
   */
  pushExternalOutput(sessionId: string, event: OutputEvent): void {
    const session = this.sessions.get(sessionId);
    if (!session) return;
    this.pushOutput(session, event);
  }

  /**
   * Discover running Claude Code sessions by reading ~/.claude/sessions/*.json.
   * Each file contains: { pid, sessionId, cwd, kind }.
   * Only registers sessions whose PID is still alive.
   */
  discoverSessions(): number {
    const sessionsDir = join(homedir(), ".claude", "sessions");
    let discovered = 0;

    // Collect live session IDs from discovery files
    const liveSessionIds = new Set<string>();

    try {
      const files = readdirSync(sessionsDir).filter((f) => f.endsWith(".json"));

      for (const file of files) {
        try {
          const data = JSON.parse(
            readFileSync(join(sessionsDir, file), "utf-8")
          );
          const { pid, sessionId, cwd } = data;
          if (!pid || !sessionId) continue;

          // Check if process is still alive
          try {
            process.kill(pid, 0);
          } catch {
            continue; // Process dead, skip
          }

          liveSessionIds.add(sessionId);

          if (this.registerExternalSession(sessionId, cwd ?? "unknown")) {
            discovered++;
            console.log(
              `[Discovery] Found session ${sessionId.slice(0, 8)}... (PID ${pid}, cwd: ${cwd})`
            );
          }
        } catch {
          // Skip malformed files
        }
      }
    } catch {
      // ~/.claude/sessions/ may not exist
    }

    // Clean up external sessions whose processes have died
    for (const [id, session] of this.sessions) {
      if (!session.process && session.status === "running" && !liveSessionIds.has(id)) {
        session.status = "idle";
        session.updatedAt = Date.now();
        this.persistSession(session);
        this.emit("status", id, "idle");
      }
    }

    return discovered;
  }

  // --- private ---

  private runPrompt(
    session: ManagedSession,
    prompt: string,
    resume: boolean
  ): void {
    const args = [
      "-p",
      "--verbose",
      "--output-format", "stream-json",
    ];

    if (resume) {
      args.push("--resume", session.id);
    } else {
      args.push("--session-id", session.id);
    }

    args.push("--", prompt);

    const proc = spawn("claude", args, {
      cwd: session.cwd,
      stdio: ["ignore", "pipe", "pipe"],
      env: { ...process.env },
    });

    session.process = proc;
    this.setStatus(session.id, "running");

    // Parse stdout line-by-line
    if (proc.stdout) {
      const rl = createInterface({ input: proc.stdout });
      rl.on("line", (line) => {
        const trimmed = line.trim();
        if (!trimmed) return;
        try {
          const event = JSON.parse(trimmed);
          this.handleStreamEvent(session, event);
        } catch {
          this.pushOutput(session, {
            type: "system",
            content: trimmed,
            timestamp: Date.now(),
          });
        }
      });
    }

    // stderr → error events
    if (proc.stderr) {
      const rl = createInterface({ input: proc.stderr });
      rl.on("line", (line) => {
        if (line.trim()) {
          this.pushOutput(session, {
            type: "error",
            content: line.trim(),
            timestamp: Date.now(),
          });
        }
      });
    }

    proc.on("exit", (code) => {
      session.process = null;
      this.setStatus(session.id, "idle");
      this.emit("exit", session.id, code);
    });

    proc.on("error", (err) => {
      this.pushOutput(session, {
        type: "error",
        content: `Process error: ${err.message}`,
        timestamp: Date.now(),
      });
      session.process = null;
      this.setStatus(session.id, "error");
    });
  }

  /**
   * Handle Claude Code's stream-json output format.
   * Format:
   *   {"type":"system","subtype":"init",...}
   *   {"type":"assistant","message":{"content":[{"type":"text","text":"..."},{"type":"tool_use","name":"...","input":{...}}]}}
   *   {"type":"result","subtype":"success","result":"..."}
   */
  private handleStreamEvent(
    session: ManagedSession,
    event: Record<string, unknown>
  ): void {
    switch (event.type) {
      case "system":
        // Init event — session started
        this.pushOutput(session, {
          type: "system",
          content: `Session initialized (${(event as Record<string, unknown>).subtype ?? "init"})`,
          timestamp: Date.now(),
        });
        break;

      case "assistant": {
        // Contains the full message with content blocks
        const message = event.message as Record<string, unknown> | undefined;
        if (!message) break;

        const content = message.content as Array<Record<string, unknown>> | undefined;
        if (!content) break;

        for (const block of content) {
          if (block.type === "text" && typeof block.text === "string") {
            this.pushOutput(session, {
              type: "assistant",
              content: block.text,
              timestamp: Date.now(),
            });
          } else if (block.type === "tool_use") {
            this.pushOutput(session, {
              type: "tool_use",
              content: `Tool: ${block.name}`,
              timestamp: Date.now(),
              toolName: block.name as string,
              toolInput: block.input,
            });
          } else if (block.type === "tool_result") {
            const resultContent = typeof block.content === "string"
              ? block.content
              : JSON.stringify(block.content);
            this.pushOutput(session, {
              type: "tool_result",
              content: resultContent,
              timestamp: Date.now(),
            });
          }
        }
        break;
      }

      case "result": {
        // Final result
        const result = typeof event.result === "string"
          ? event.result
          : JSON.stringify(event.result);
        this.pushOutput(session, {
          type: "system",
          content: `Completed: ${(result as string).slice(0, 200)}`,
          timestamp: Date.now(),
        });
        break;
      }

      default:
        // Other event types (tool execution progress, etc.)
        this.pushOutput(session, {
          type: "system",
          content: JSON.stringify(event).slice(0, 300),
          timestamp: Date.now(),
        });
        break;
    }
  }

  private pushOutput(session: ManagedSession, event: OutputEvent): void {
    const prevQuery = session.lastQuery;
    if (event.type === "user" && event.content.trim()) {
      session.lastQuery = event.content.trim();
    }
    session.outputBuffer.push(event);
    session.updatedAt = Date.now();
    if (session.outputBuffer.length > this.outputBufferSize) {
      session.outputBuffer.shift();
    }
    this.persistSession(session);
    this.emit("output", session.id, event);
    // Notify when lastQuery changes (for external sessions updated via hooks/JSONL)
    if (session.lastQuery !== prevQuery && session.lastQuery) {
      this.emit("session_updated", session.id);
    }
  }

  private setStatus(sessionId: string, status: SessionStatus): void {
    const session = this.sessions.get(sessionId);
    if (session && session.status !== status) {
      session.status = status;
      session.updatedAt = Date.now();
      this.persistSession(session);
      this.emit("status", sessionId, status);
    }
  }

  private toInfo(s: ManagedSession): SessionInfo {
    return {
      id: s.id,
      cwd: s.cwd,
      status: s.status,
      createdAt: s.createdAt,
      tokenUsage: s.tokenUsage.inputTokens + s.tokenUsage.outputTokens > 0
        ? s.tokenUsage
        : undefined,
      lastQuery: s.lastQuery ?? undefined,
    };
  }

  private restoreSessions(): void {
    for (const persisted of this.store.listSessions()) {
      this.sessions.set(persisted.id, {
        id: persisted.id,
        cwd: persisted.cwd,
        status: this.normalizeRestoredStatus(persisted.status),
        createdAt: persisted.createdAt,
        updatedAt: persisted.updatedAt,
        process: null,
        outputBuffer: persisted.outputBuffer,
        jsonlLinesRead: 0,
        tokenUsage: emptyTokenUsage(),
        lastQuery: null,
      });
    }
  }

  private normalizeRestoredStatus(status: SessionStatus): SessionStatus {
    if (status === "running" || status === "waiting_permission") {
      return "idle";
    }
    return status;
  }

  /**
   * Find the JSONL conversation file for a session.
   * Claude Code stores conversations at:
   *   ~/.claude/projects/<project-hash>/<sessionId>.jsonl
   */
  private findJsonlPath(sessionId: string): string | null {
    const projectsDir = join(homedir(), ".claude", "projects");
    try {
      const projectDirs = readdirSync(projectsDir);
      for (const dir of projectDirs) {
        const jsonlPath = join(projectsDir, dir, `${sessionId}.jsonl`);
        if (existsSync(jsonlPath)) {
          return jsonlPath;
        }
      }
    } catch {
      // projects dir may not exist
    }
    return null;
  }

  /**
   * Read new lines from a session's JSONL conversation file.
   * Extracts user messages and assistant text output.
   */
  syncJsonl(session: ManagedSession): void {
    const jsonlPath = this.findJsonlPath(session.id);
    if (!jsonlPath) return;

    try {
      const content = readFileSync(jsonlPath, "utf-8");
      const lines = content.split("\n").filter((l) => l.trim());

      // Only process new lines
      const newLines = lines.slice(session.jsonlLinesRead);
      if (newLines.length === 0) return;

      session.jsonlLinesRead = lines.length;

      for (const line of newLines) {
        try {
          const obj = JSON.parse(line);
          const msgType = obj.type;
          const message = obj.message;

          if (msgType === "user" && message) {
            const text = this.extractMessageText(message.content);
            if (text) {
              this.pushOutput(session, {
                type: "user",
                content: text,
                timestamp: Date.now(),
              });
            }
          } else if (msgType === "assistant" && message) {
            // Accumulate token usage
            const usage = message.usage as Record<string, number> | undefined;
            if (usage) {
              session.tokenUsage.inputTokens += usage.input_tokens ?? 0;
              session.tokenUsage.outputTokens += usage.output_tokens ?? 0;
              session.tokenUsage.cacheReadTokens += usage.cache_read_input_tokens ?? 0;
              session.tokenUsage.cacheWriteTokens += usage.cache_creation_input_tokens ?? 0;
              session.tokenUsage.estimatedCostUsd = computeCost(session.tokenUsage);
            }
            // Extract assistant text blocks
            const content = message.content;
            if (Array.isArray(content)) {
              for (const block of content) {
                if (block.type === "text" && block.text) {
                  this.pushOutput(session, {
                    type: "assistant",
                    content: block.text,
                    timestamp: Date.now(),
                  });
                }
              }
            }
          }
        } catch {
          // Skip malformed lines
        }
      }
    } catch {
      // File read error — skip
    }
  }

  /**
   * Sync all external sessions (no child process) from their JSONL files.
   */
  syncAllJsonl(): void {
    for (const session of this.sessions.values()) {
      if (!session.process) {
        this.syncJsonl(session);
      }
    }
  }

  /**
   * Extract plain text from a Claude message content array.
   */
  private extractMessageText(content: unknown): string {
    if (typeof content === "string") return content;
    if (!Array.isArray(content)) return "";

    const parts: string[] = [];
    for (const block of content) {
      if (typeof block === "string") {
        parts.push(block);
      } else if (block?.type === "text" && typeof block.text === "string") {
        parts.push(block.text);
      }
    }
    return parts.join("");
  }

  private persistSession(session: ManagedSession): void {
    this.dirtySessionIds.add(session.id);
    if (!this.persistTimer) {
      this.persistTimer = setTimeout(() => {
        this.flushDirtySessions();
      }, 2000);
    }
  }

  private flushDirtySessions(): void {
    this.persistTimer = null;
    for (const id of this.dirtySessionIds) {
      const session = this.sessions.get(id);
      if (session) {
        const persisted: PersistedSession = {
          id: session.id,
          cwd: session.cwd,
          status: session.status,
          createdAt: session.createdAt,
          updatedAt: session.updatedAt,
          outputBuffer: session.outputBuffer,
        };
        this.store.upsertSession(persisted);
      }
    }
    this.dirtySessionIds.clear();
  }
}

function emptyTokenUsage(): TokenUsage {
  return {
    inputTokens: 0,
    outputTokens: 0,
    cacheReadTokens: 0,
    cacheWriteTokens: 0,
    estimatedCostUsd: 0,
  };
}

/** Compute estimated cost in USD based on Claude Opus 4 pricing */
function computeCost(u: TokenUsage): number {
  const inputCost = (u.inputTokens / 1_000_000) * 15;
  const outputCost = (u.outputTokens / 1_000_000) * 75;
  const cacheReadCost = (u.cacheReadTokens / 1_000_000) * 1.5;
  const cacheWriteCost = (u.cacheWriteTokens / 1_000_000) * 18.75;
  return Math.round((inputCost + outputCost + cacheReadCost + cacheWriteCost) * 1000) / 1000;
}
