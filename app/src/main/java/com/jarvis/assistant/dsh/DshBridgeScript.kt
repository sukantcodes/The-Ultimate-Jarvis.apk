package com.jarvis.assistant.dsh

import com.jarvis.assistant.tools.terminal.TermuxProcessControl

/**
 * Generates the self-contained Termux bash bootstrap and Node.js sync/runner bridge for DSH.
 *
 * Neither script ever contains API keys, user tasks, or secrets: sensitive data travels once
 * over an ephemeral loopback TCP socket (`127.0.0.1`) authenticated by a one-time [nonce].
 */
object DshBridgeScript {

    /** Constructs the complete tracked Termux shell script for a single DSH invocation. */
    fun buildTermuxLaunchScript(
        token: String,
        syncPort: Int,
        outPort: Int,
        errPort: Int,
        nonce: String
    ): String {
        require(TermuxProcessControl.isValidToken(token)) { "Invalid process token." }
        require(syncPort in 1..65535 && outPort in 1..65535 && errPort in 1..65535) { "Invalid loopback port." }
        require(Regex("^[A-Za-z0-9]{16,64}$").matches(nonce)) { "Invalid sync nonce." }

        val marker = "__JARVIS_DSH_BRIDGE_${token}__"
        val body = """
            if [ -z "§{HOME:-}" ]; then HOME="§(cd ~ 2>/dev/null && pwd || printf '%s' '/data/data/com.termux/files/home')"; fi
            export HOME
            if [ -z "§{PREFIX:-}" ]; then
              if [ -n "§{SHELL:-}" ] && [ "§{SHELL%/bin/*}" != "§SHELL" ] && [ -d "§{SHELL%/bin/*}/bin" ]; then
                PREFIX="§{SHELL%/bin/*}"
              elif [ -d "/data/data/com.termux/files/usr/bin" ]; then
                PREFIX="/data/data/com.termux/files/usr"
              fi
            fi
            if [ -n "§{PREFIX:-}" ]; then
              export PREFIX
              export PATH="§PREFIX/bin:§PREFIX/bin/applets:§HOME/.local/bin:§{PATH:-}"
            fi
            if [ -z "§{TMPDIR:-}" ] && [ -n "§{PREFIX:-}" ] && [ -d "§PREFIX/tmp" ]; then
              export TMPDIR="§PREFIX/tmp"
            fi
            mkdir -p "§HOME/.jarvis-run" 2>/dev/null
            __jv_bridge="§HOME/.jarvis-run/dsh-bridge-TOKEN.mjs"
            command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock >/dev/null 2>&1
            __jv_cleanup() {
              rm -f "§HOME/.jarvis-run/TOKEN.pid" "§__jv_bridge" 2>/dev/null
              __jv_busy=0
              for __o in "§HOME/.jarvis-run/"*.pid; do
                [ -f "§__o" ] || continue
                __op="§(cat "§__o" 2>/dev/null)"
                case "§__op" in ''|*[!0-9]*) continue;; esac
                kill -0 "§__op" 2>/dev/null && __jv_busy=1
              done
              if [ "§__jv_busy" = 0 ]; then command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock >/dev/null 2>&1; fi
            }
            trap '__jv_cleanup' EXIT

            __jv_emit_missing() {
              __jv_code="§1"; __jv_msg="§2"
              if exec 8<>/dev/tcp/127.0.0.1/OUT_PORT 2>/dev/null; then
                printf '{"type":"error","code":"%s","message":"%s"}\n' "§__jv_code" "§__jv_msg" >&8
                exec 8>&-
              fi
              if exec 7<>/dev/tcp/127.0.0.1/ERR_PORT 2>/dev/null; then
                printf '%s\n' "§__jv_msg" >&7
                exec 7>&-
              fi
              printf '%s\n' "§__jv_msg" >&2
            }

            __jv_node="§(command -v node 2>/dev/null || true)"
            if [ -z "§__jv_node" ] && [ -n "§{PREFIX:-}" ] && [ -x "§PREFIX/bin/node" ]; then __jv_node="§PREFIX/bin/node"; fi
            if [ -z "§__jv_node" ]; then
              __jv_emit_missing "NODE_NOT_FOUND" "Node.js is not installed in Termux. Open Terminal and run: pkg install nodejs"
              exit 127
            fi

            __jv_dsh="§(command -v dsh 2>/dev/null || true)"
            if [ -z "§__jv_dsh" ] && [ -n "§{PREFIX:-}" ] && [ -x "§PREFIX/bin/dsh" ]; then __jv_dsh="§PREFIX/bin/dsh"; fi
            if [ -z "§__jv_dsh" ] && [ -x "§HOME/.local/bin/dsh" ]; then __jv_dsh="§HOME/.local/bin/dsh"; fi
            if [ -z "§__jv_dsh" ]; then
              __jv_emit_missing "DSH_NOT_FOUND" "DeepSeek Harness (dsh) is not installed in Termux. Open Terminal and run: pkg install nodejs && npm install -g @deepseek-ai/dsh"
              exit 127
            fi

            umask 077
            cat <<'__MARKER__' > "§__jv_bridge"
            NODE_BRIDGE_PLACEHOLDER
            __MARKER__
            chmod 700 "§__jv_bridge" 2>/dev/null || true
            export JARVIS_DSH_BIN="§__jv_dsh"
            "§__jv_node" "§__jv_bridge" "SYNC_PORT" "OUT_PORT" "ERR_PORT" "NONCE"
            exit §?
        """.trimIndent()
            .replace("§", "$")
            .replace("TOKEN", token)
            .replace("SYNC_PORT", syncPort.toString())
            .replace("OUT_PORT", outPort.toString())
            .replace("ERR_PORT", errPort.toString())
            .replace("NONCE", nonce)
            .replace("__MARKER__", marker)
            .replace("NODE_BRIDGE_PLACEHOLDER", NODE_BRIDGE_JS)

        return TermuxProcessControl.track(body, token)
    }

    /**
     * Static ES module executed inside Termux by Node.js.
     *
     * Kept free of secrets/user inputs so the script itself is static and testable under Termux Node directly.
     */
    val NODE_BRIDGE_JS: String = """
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';
import { pathToFileURL } from 'node:url';
import { spawn } from 'node:child_process';

const [syncPortStr, outPortStr, errPortStr, nonce] = process.argv.slice(2);
const syncPort = Number(syncPortStr);
const outPort = Number(outPortStr);
const errPort = Number(errPortStr);

function connectSocket(port) {
  return new Promise((resolve, reject) => {
    const sock = net.createConnection({ host: '127.0.0.1', port });
    sock.setNoDelay(true);
    sock.once('connect', () => resolve(sock));
    sock.once('error', reject);
  });
}

function readSyncPayload(port, token) {
  return new Promise((resolve, reject) => {
    const sock = net.createConnection({ host: '127.0.0.1', port });
    const chunks = [];
    sock.once('connect', () => {
      sock.write(token + '\n');
    });
    sock.on('data', (chunk) => chunks.push(chunk));
    sock.once('end', () => {
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
      } catch (e) {
        reject(new Error('Invalid sync payload received from Jarvis: ' + e.message));
      }
    });
    sock.once('error', reject);
  });
}

function findDshPackageRoot(dshBinPath) {
  let dir = path.dirname(fs.realpathSync(dshBinPath));
  while (dir && dir !== path.dirname(dir)) {
    const pkgPath = path.join(dir, 'package.json');
    if (fs.existsSync(pkgPath)) {
      try {
        const pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));
        if (pkg.name === '@deepseek-ai/dsh') return dir;
      } catch {}
    }
    dir = path.dirname(dir);
  }
  if (process.env.PREFIX) {
    const fallback = path.join(process.env.PREFIX, 'lib', 'node_modules', '@deepseek-ai', 'dsh');
    if (fs.existsSync(path.join(fallback, 'package.json'))) return fallback;
  }
  return null;
}

function resolveDshBinary() {
  const fromEnv = process.env.JARVIS_DSH_BIN;
  if (fromEnv && fs.existsSync(fromEnv)) return fromEnv;
  const searchDirs = [
    ...(process.env.PATH ? process.env.PATH.split(path.delimiter) : []),
    ...(process.env.PREFIX ? [path.join(process.env.PREFIX, 'bin')] : []),
    path.join(os.homedir(), '.local', 'bin'),
  ];
  for (const dir of searchDirs) {
    if (!dir) continue;
    const candidate = path.join(dir, 'dsh');
    if (fs.existsSync(candidate)) return candidate;
  }
  if (process.env.PREFIX) {
    const fallbackBin = path.join(process.env.PREFIX, 'lib', 'node_modules', '@deepseek-ai', 'dsh', 'lib', 'bin.js');
    if (fs.existsSync(fallbackBin)) return fallbackBin;
  }
  return null;
}

function formatEnvValue(val) {
  const s = String(val);
  if (/^[A-Za-z0-9_./:@+-]+$/.test(s)) return s;
  if (!s.includes("'") && !s.includes('\n') && !s.includes('\r')) return "'" + s + "'";
  return JSON.stringify(s);
}

function updateEnvText(existingText, key, value) {
  const lines = existingText ? existingText.replace(/\r\n/g, '\n').split('\n') : [];
  const nextLines = [];
  let replaced = false;
  const keyRe = new RegExp('^\\s*(?:export\\s+)?' + key + '\\s*=');
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (i === lines.length - 1 && line === '') continue;
    if (keyRe.test(line)) {
      if (value !== null && value !== undefined && value !== '' && !replaced) {
        nextLines.push(key + '=' + formatEnvValue(value));
        replaced = true;
      }
      continue;
    }
    nextLines.push(line);
  }
  if (value !== null && value !== undefined && value !== '' && !replaced) {
    nextLines.push(key + '=' + formatEnvValue(value));
  }
  return nextLines.length > 0 ? nextLines.join('\n') + '\n' : '';
}

function makeJsExprScalar(yamlMod, expr) {
  const scalar = new yamlMod.Scalar(expr);
  scalar.tag = 'tag:yaml.org,2002:js';
  return scalar;
}

function sanitizePromptText(text) {
  return String(text || '').replace(/\{\{/g, '{ {').replace(/\}\}/g, '} }');
}

function upsertPatchEntry(doc, yamlMod, id, buildEntryObj) {
  const items = doc.contents.items;
  const idx = items.findLastIndex((item, i) =>
    yamlMod.isMap(item) && doc.getIn([i, 'id']) === id && !item.has('insert')
  );
  if (idx < 0) {
    doc.add(doc.createNode({ id, ...buildEntryObj(null) }));
    return;
  }
  const existing = items[idx].toJSON();
  const nextObj = buildEntryObj(existing);
  const existingMap = items[idx];
  for (const [k, v] of Object.entries(nextObj)) {
    existingMap.set(k, doc.createNode(v));
  }
}

function disableEntryIfPresent(doc, yamlMod, id) {
  const items = doc.contents.items;
  const idx = items.findLastIndex((item, i) =>
    yamlMod.isMap(item) && doc.getIn([i, 'id']) === id && !item.has('insert')
  );
  if (idx < 0) {
    doc.add(doc.createNode({ id, disabled: true }));
  } else {
    items[idx].set('disabled', true);
  }
}

function buildProviderYamlObject(yamlMod, sync) {
  const profileObj = {
    displayName: sync.displayName || 'Jarvis Active Provider',
    api: sync.api,
    baseURL: sync.baseUrl,
    models: [
      {
        id: sync.modelId,
        name: sync.modelId,
        input: sync.supportsImages ? ['text', 'image'] : ['text'],
      },
    ],
  };
  if (sync.apiKeyEnv) profileObj.apiKeyEnv = sync.apiKeyEnv;

  const compat = {};
  if (typeof sync.supportsDeveloperRole === 'boolean') compat.supportsDeveloperRole = sync.supportsDeveloperRole;
  if (typeof sync.maxTokensField === 'string' && sync.maxTokensField.length > 0) compat.maxTokensField = sync.maxTokensField;
  if (Object.keys(compat).length > 0) profileObj.compat = compat;

  const headers = {};
  if (sync.extraHeaders && typeof sync.extraHeaders === 'object') {
    for (const [hk, hv] of Object.entries(sync.extraHeaders)) {
      if (hk && typeof hv === 'string') headers[hk] = hv;
    }
  }
  if (sync.authHeaderName && sync.apiKeyEnv) {
    headers[sync.authHeaderName] = makeJsExprScalar(yamlMod, 'process.env.' + sync.apiKeyEnv + " ?? ''");
  } else if (!sync.apiKeyEnv && sync.api === 'openai-completions') {
    const hasAuth = Object.keys(headers).some((k) => k.toLowerCase() === 'authorization');
    if (!hasAuth) headers.Authorization = 'Bearer local';
  }
  if (Object.keys(headers).length > 0) profileObj.headers = headers;
  return profileObj;
}

async function syncDshConfiguration(dshRoot, sync, runtime) {
  const req = createRequire(path.join(dshRoot, 'package.json'));
  const yamlMod = await import(pathToFileURL(req.resolve('yaml')).href);
  const atomicMod = await import(pathToFileURL(req.resolve('@deepseek-ai/dsh-atomic-write')).href);
  const homePathsMod = await import(pathToFileURL(req.resolve('@deepseek-ai/dsh-home-paths')).href);

  const dshHome = homePathsMod.resolveDshHome();
  const profileDir = path.join(dshHome, 'profiles', 'headless');
  await fsp.mkdir(profileDir, { recursive: true, mode: 0o700 });

  const patchPath = path.join(profileDir, 'cordis.patch.yml');
  const envPath = path.join(dshHome, '.env');

  await atomicMod.withFileLock(patchPath, async () => {
    let rawEnv = '';
    try { rawEnv = await fsp.readFile(envPath, 'utf8'); } catch (e) { if (e.code !== 'ENOENT') throw e; }
    const nextEnv = updateEnvText(rawEnv, sync.apiKeyEnv || 'JARVIS_PROVIDER_API_KEY', sync.apiKey ?? '');
    if (nextEnv !== rawEnv) {
      await atomicMod.writeFileAtomic(envPath, nextEnv, { mode: 0o600, dirMode: 0o700 });
    }

    let rawPatch = '[]\n';
    try { rawPatch = await fsp.readFile(patchPath, 'utf8'); } catch (e) { if (e.code !== 'ENOENT') throw e; }
    if (!rawPatch.trim()) rawPatch = '[]\n';

    const doc = yamlMod.parseDocument(rawPatch, {
      customTags: [{ tag: 'tag:yaml.org,2002:js', resolve: (v) => v }],
    });
    if (doc.errors && doc.errors.length > 0) throw doc.errors[0];
    if (!yamlMod.isSeq(doc.contents)) {
      throw new Error('DSH profile cordis.patch.yml must be a YAML sequence');
    }
    doc.contents.flow = false;

    const nextProviderNodeObj = buildProviderYamlObject(yamlMod, sync);
    upsertPatchEntry(doc, yamlMod, 'llm-pi-ai', (existing) => {
      const existingCfg = (existing && existing.config && typeof existing.config === 'object') ? { ...existing.config } : {};
      const existingProviders = (existingCfg.providers && typeof existingCfg.providers === 'object' && !Array.isArray(existingCfg.providers))
        ? { ...existingCfg.providers }
        : {};
      existingProviders[sync.providerId] = nextProviderNodeObj;
      return {
        ...existingCfg ? {} : {},
        config: {
          ...existingCfg,
          providers: existingProviders,
        },
      };
    });

    // Preserve any raw !!js scalar tags that existed on other provider entries by updating in-place via AST when possible
    const llmIdx = doc.contents.items.findLastIndex((item, i) => yamlMod.isMap(item) && doc.getIn([i, 'id']) === 'llm-pi-ai');
    if (llmIdx >= 0) {
      const prevDoc = yamlMod.parseDocument(rawPatch, {
        customTags: [{ tag: 'tag:yaml.org,2002:js', resolve: (v) => v }],
      });
      if (yamlMod.isSeq(prevDoc.contents)) {
        const prevIdx = prevDoc.contents.items.findLastIndex((item, i) => yamlMod.isMap(item) && prevDoc.getIn([i, 'id']) === 'llm-pi-ai');
        if (prevIdx >= 0) {
          const prevProviders = prevDoc.getIn([prevIdx, 'config', 'providers']);
          if (yamlMod.isMap(prevProviders)) {
            for (const pair of prevProviders.items) {
              const key = pair.key?.value;
              if (key && key !== sync.providerId) {
                doc.setIn([llmIdx, 'config', 'providers', key], pair.value);
              }
            }
          }
        }
      }
    }

    upsertPatchEntry(doc, yamlMod, 'agent-default-model', (existing) => {
      const existingCfg = (existing && existing.config && typeof existing.config === 'object') ? { ...existing.config } : {};
      return {
        config: {
          ...existingCfg,
          provider: sync.providerId,
          model: sync.modelId,
        },
      };
    });

    if (process.platform === 'android') {
      for (const androidDisableId of ['session-persistence-jsonl', 'agent-team', 'tool-agent-team', 'session-checkpoint-policy']) {
        disableEntryIfPresent(doc, yamlMod, androidDisableId);
      }
    }

    await atomicMod.writeFileAtomic(patchPath, String(doc), { mode: 0o600, dirMode: 0o700 });
  }, { waitMs: 10_000 });

  return { dshHome, profileDir, yamlMod, atomicMod };
}

function buildOverlayPatchYaml(yamlMod, promptCfg, runtime) {
  const doc = new yamlMod.Document([]);
  if (promptCfg && promptCfg.systemPrompt) {
    doc.add(doc.createNode({
      id: 'system-prompt',
      config: {
        includeHarnessIdentity: true,
        includeRuntimeContext: true,
        personaPrefix: sanitizePromptText(promptCfg.systemPrompt),
      },
    }));
  }
  doc.add(doc.createNode({ id: 'session-title', disabled: true }));
  doc.add(doc.createNode({ id: 'session-title-llm', disabled: true }));
  if (process.platform === 'android') {
    for (const id of ['session-persistence-jsonl', 'agent-team', 'tool-agent-team', 'session-checkpoint-policy']) {
      doc.add(doc.createNode({ id, disabled: true }));
    }
  }
  if (runtime && runtime.disableTools) {
    for (const id of [
      'tool-bash', 'tool-fs', 'tool-fs-search', 'tool-jobs', 'tool-working-directory',
      'tool-skill', 'tool-subagent-control', 'tool-subagent', 'tool-subagent-fork',
      'tool-workflow', 'tool-todo', 'tool-goal', 'tool-web'
    ]) {
      doc.add(doc.createNode({ id, disabled: true }));
    }
  }
  return String(doc);
}

let outSock = null;
let errSock = null;
const emitOut = (line) => { if (outSock && !outSock.destroyed) outSock.write(line); else process.stdout.write(line); };
const emitErr = (line) => { if (errSock && !errSock.destroyed) errSock.write(line); else process.stderr.write(line); };

let overlayPath = null;
let activeChild = null;

function handleSignal(sig) {
  if (activeChild && !activeChild.killed) {
    try { activeChild.kill(sig); } catch {}
  }
}
process.on('SIGTERM', () => handleSignal('SIGTERM'));
process.on('SIGINT', () => handleSignal('SIGINT'));

try {
  [outSock, errSock] = await Promise.all([connectSocket(outPort), connectSocket(errPort)]);
  const payload = await readSyncPayload(syncPort, nonce);

  const dshBin = resolveDshBinary();
  if (!dshBin) {
    const msg = 'DeepSeek Harness (dsh) is not installed in Termux. Open Terminal and run: pkg install nodejs && npm install -g @deepseek-ai/dsh';
    emitOut(JSON.stringify({ type: 'error', code: 'DSH_NOT_FOUND', message: msg }) + '\n');
    emitErr(msg + '\n');
    process.exit(127);
  }
  const dshRoot = findDshPackageRoot(dshBin);
  if (!dshRoot) {
    const msg = 'Resolved dsh binary at ' + dshBin + ', but could not locate @deepseek-ai/dsh package root.';
    emitOut(JSON.stringify({ type: 'error', code: 'DSH_NOT_FOUND', message: msg }) + '\n');
    emitErr(msg + '\n');
    process.exit(127);
  }

  const { dshHome, yamlMod, atomicMod } = await syncDshConfiguration(dshRoot, payload.sync, payload.runtime);

  if (payload.syncOnly) {
    emitOut(JSON.stringify({ type: 'status', phase: 'synced', provider: payload.sync.providerId, model: payload.sync.modelId }) + '\n');
    outSock.end();
    errSock.end();
    process.exit(0);
  }

  const runDir = path.join(os.homedir(), '.jarvis-run');
  await fsp.mkdir(runDir, { recursive: true, mode: 0o700 });
  overlayPath = path.join(runDir, 'dsh-overlay-' + nonce + '.yml');
  await atomicMod.writeFileAtomic(overlayPath, buildOverlayPatchYaml(yamlMod, payload.prompt, payload.runtime), { mode: 0o600, dirMode: 0o700 });

  let targetCwd = path.join(os.homedir(), 'jarvis-workspace');
  if (payload.workdir && typeof payload.workdir === 'string' && payload.workdir.trim()) {
    try {
      if (fs.statSync(payload.workdir).isDirectory()) targetCwd = payload.workdir;
    } catch {}
  }
  if (!fs.existsSync(targetCwd)) fs.mkdirSync(targetCwd, { recursive: true });

  const childEnv = {
    ...process.env,
    DSH_HOME: dshHome,
  };
  const keyEnvName = payload.sync.apiKeyEnv || 'JARVIS_PROVIDER_API_KEY';
  if (payload.sync.apiKey) childEnv[keyEnvName] = payload.sync.apiKey;
  else delete childEnv[keyEnvName];

  const args = [
    '--profile', 'headless',
    '--patch', overlayPath,
    '--permission-mode', payload.runtime?.permissionMode || 'danger-full-access',
    '--approval-policy', payload.runtime?.approvalPolicy || 'never',
    '--json',
    '-',
  ];

  const exitCode = await new Promise((resolveExit) => {
    const startChild = (cmd, cmdArgs) => {
      const child = spawn(cmd, cmdArgs, {
        cwd: targetCwd,
        env: childEnv,
        stdio: ['pipe', 'pipe', 'pipe'],
      });
      activeChild = child;
      child.stdout.on('data', (chunk) => emitOut(chunk));
      child.stderr.on('data', (chunk) => emitErr(chunk));
      child.once('error', (err) => {
        if ((err.code === 'ENOEXEC' || err.code === 'ENOENT') && cmd === dshBin) {
          startChild(process.execPath, [dshBin, ...cmdArgs]);
          return;
        }
        const msg = 'Failed to launch dsh: ' + err.message;
        emitOut(JSON.stringify({ type: 'error', code: 'DSH_LAUNCH_FAILED', message: msg }) + '\n');
        emitErr(msg + '\n');
        resolveExit(1);
      });
      child.once('close', (code, signal) => {
        resolveExit(code ?? (signal ? 143 : 1));
      });
      child.stdin.end(payload.task || '', 'utf8');
    };
    startChild(dshBin, args);
  });

  await new Promise((r) => {
    let pending = 2;
    const done = () => { if (--pending === 0) r(); };
    if (outSock && !outSock.destroyed) outSock.end(done); else done();
    if (errSock && !errSock.destroyed) errSock.end(done); else done();
  });
  process.exit(exitCode);
} catch (error) {
  const msg = error instanceof Error ? error.message : String(error);
  emitOut(JSON.stringify({ type: 'error', message: msg }) + '\n');
  emitErr('jarvis-dsh-bridge: ' + msg + '\n');
  process.exit(1);
} finally {
  if (overlayPath) {
    try { fs.unlinkSync(overlayPath); } catch {}
  }
}
""".trimIndent()
}
