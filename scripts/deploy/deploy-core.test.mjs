import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const source = path.dirname(fileURLToPath(import.meta.url));

// Execute the complete deployment entry in an isolated checkout. Only the runtime
// manager, build and external commands are substituted; artifact operations use real files.
function deploy(failure = '', sameBuildPath = false) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'framework-deploy-test-'));
  try {
    const scripts = path.join(root, 'scripts/deploy');
    const bin = path.join(root, 'bin');
    const target = path.join(root, 'framework-core/target/framework-core-0.1.0-SNAPSHOT.jar');
    const current = sameBuildPath ? target : path.join(root, 'runtime/core.jar');
    const plugins = path.join(path.dirname(current), 'startup-plugins');
    for (const directory of [scripts, bin, path.dirname(target), path.dirname(current), plugins])
      fs.mkdirSync(directory, { recursive: true });
    for (const name of ['deploy-core.sh', 'startup-plugin-artifacts.sh'])
      fs.copyFileSync(path.join(source, name), path.join(scripts, name));
    fs.writeFileSync(current, 'old-core');
    fs.writeFileSync(path.join(plugins, 'framework-plugin-auth.jar'), 'old-auth');
    fs.writeFileSync(path.join(plugins, 'company-login.jar'), 'company-login');
    fs.writeFileSync(path.join(root, 'state'), 'running');
    fs.writeFileSync(path.join(root, 'actions'), '');
    fs.writeFileSync(path.join(root, 'config'), `FRAMEWORK_CORE_MANAGER=process
FRAMEWORK_CORE_BACKUP_DIR="$DEPLOY_TEST_ROOT/backups"
`);
    fs.writeFileSync(path.join(scripts, 'core-deploy-manager.sh'), `
manager_require_config() { :; }
manager_resolve_jar() { printf '%s\\n' "$DEPLOY_TEST_CURRENT"; }
manager_is_active() { [[ "$(cat "$DEPLOY_TEST_ROOT/state")" == running ]]; }
manager_canonicalize_jar_path() { printf '%s\\n' "$1"; }
manager_stop() {
  if [[ "$DEPLOY_TEST_FAILURE" == stop ]]; then printf 'STOP_FAILED\\n' >> "$DEPLOY_TEST_ROOT/actions"; return 1; fi
  printf 'STOP\\n' >> "$DEPLOY_TEST_ROOT/actions"
  printf stopped > "$DEPLOY_TEST_ROOT/state"
}
manager_start() {
  printf 'START:%s:%s\\n' "$(cat "$DEPLOY_TEST_CURRENT")" "$(cat "$DEPLOY_TEST_PLUGINS/framework-plugin-auth.jar")" >> "$DEPLOY_TEST_ROOT/actions"
  if [[ "$DEPLOY_TEST_FAILURE" == start && "$(cat "$DEPLOY_TEST_CURRENT")" == new-core ]]; then return 1; fi
  if [[ "$DEPLOY_TEST_FAILURE" == restart && -e "$DEPLOY_TEST_ROOT/health-failed" ]]; then return 1; fi
  printf running > "$DEPLOY_TEST_ROOT/state"
}
manager_health_check() {
  if [[ "$DEPLOY_TEST_FAILURE" == health || "$DEPLOY_TEST_FAILURE" == restart ]]; then
    if [[ ! -e "$DEPLOY_TEST_ROOT/health-failed" ]]; then touch "$DEPLOY_TEST_ROOT/health-failed"; return 1; fi
  fi
  printf '200\\n'
}
manager_show_status() { :; }
`);
    const commands = {
      id: 'printf "0\\n"',
      git: `if [[ "$1" == -C ]]; then printf '%s\\n' "$DEPLOY_TEST_ROOT"
elif [[ "$1" == branch ]]; then printf 'main\\n'
elif [[ "$1" == rev-parse ]]; then printf 'test-commit\\n'
fi`,
      mvn: `mkdir -p "$DEPLOY_TEST_ROOT/framework-core/target" "$DEPLOY_TEST_ROOT/framework-plugin-auth/target"
if [[ "$DEPLOY_TEST_FAILURE" == build ]]; then rm -f "$DEPLOY_TEST_ROOT/framework-core/target/framework-core-0.1.0-SNAPSHOT.jar"; exit 1; fi
printf new-core > "$DEPLOY_TEST_ROOT/framework-core/target/framework-core-0.1.0-SNAPSHOT.jar"
printf new-auth > "$DEPLOY_TEST_ROOT/framework-plugin-auth/target/framework-plugin-auth-0.1.0-SNAPSHOT.jar"`,
      install: `destination="\${@: -1}"
if [[ "$DEPLOY_TEST_FAILURE" == prepare-core && "$destination" == "$DEPLOY_TEST_CURRENT.new" ]]; then exit 1; fi
if [[ "$DEPLOY_TEST_FAILURE" == prepare-auth && "$destination" == "$DEPLOY_TEST_PLUGINS/framework-plugin-auth.jar.new" ]]; then exit 1; fi
exec /usr/bin/install "$@"`,
      mv: `original="\${@: -2:1}"
if [[ "$DEPLOY_TEST_FAILURE" == promote-core && "$original" == "$DEPLOY_TEST_CURRENT.new" ]]; then exit 1; fi
if [[ "$DEPLOY_TEST_FAILURE" == promote-auth && "$original" == "$DEPLOY_TEST_PLUGINS/framework-plugin-auth.jar.new" ]]; then exit 1; fi
exec /bin/mv "$@"`,
    };
    for (const [name, body] of Object.entries(commands)) {
      fs.writeFileSync(path.join(bin, name), `#!/usr/bin/env bash\n${body}\n`, { mode: 0o755 });
    }
    const result = spawnSync('bash', [path.join(scripts, 'deploy-core.sh')], {
      encoding: 'utf8', input: 'DB_BACKUP_DONE\n', timeout: 15000,
      env: { ...process.env, PATH: `${bin}:${process.env.PATH}`, FRAMEWORK_CORE_DEPLOY_CONFIG: path.join(root, 'config'),
        FRAMEWORK_CORE_STARTUP_PLUGIN_DIR: plugins, DEPLOY_TEST_ROOT: root, DEPLOY_TEST_CURRENT: current,
        DEPLOY_TEST_PLUGINS: plugins, DEPLOY_TEST_FAILURE: failure },
    });
    assert.ifError(result.error);
    return { ...result, core: fs.readFileSync(current, 'utf8'),
      auth: fs.readFileSync(path.join(plugins, 'framework-plugin-auth.jar'), 'utf8'),
      company: fs.readFileSync(path.join(plugins, 'company-login.jar'), 'utf8'),
      state: fs.readFileSync(path.join(root, 'state'), 'utf8'),
      actions: fs.readFileSync(path.join(root, 'actions'), 'utf8').trim().split('\n').filter(Boolean) };
  } finally { fs.rmSync(root, { recursive: true, force: true }); }
}

for (const failure of ['prepare-core', 'prepare-auth']) {
  test(`${failure} failure leaves the old release running without stopping it`, () => {
    const result = deploy(failure);
    assert.notEqual(result.status, 0, result.stdout);
    assert.equal(result.state, 'running');
    assert.equal(result.core, 'old-core');
    assert.equal(result.auth, 'old-auth');
    assert.deepEqual(result.actions, []);
  });
}

for (const failure of ['promote-core', 'promote-auth', 'start', 'health']) {
  test(`${failure} failure restores the artifact pair and restarts the old release`, () => {
    const result = deploy(failure);
    assert.notEqual(result.status, 0, result.stdout);
    assert.equal(result.state, 'running');
    assert.equal(result.core, 'old-core');
    assert.equal(result.auth, 'old-auth');
    assert.equal(result.company, 'company-login');
    assert.equal(result.actions.at(-1), 'START:old-core:old-auth');
  });
}

test('cannot confirm stop and therefore leaves the active release and artifacts untouched', () => {
  const result = deploy('stop');
  assert.notEqual(result.status, 0);
  assert.equal(result.state, 'running');
  assert.equal(result.core, 'old-core');
  assert.equal(result.auth, 'old-auth');
  assert.deepEqual(result.actions, ['STOP_FAILED', 'STOP_FAILED']);
  assert.match(result.stderr, /cannot confirm runtime stopped/);
});

test('a build failure restores a live JAR inside Maven target without restarting', () => {
  const result = deploy('build', true);
  assert.notEqual(result.status, 0);
  assert.equal(result.core, 'old-core');
  assert.equal(result.state, 'running');
  assert.deepEqual(result.actions, []);
});

test('reports failure to restart the previous release instead of claiming rollback success', () => {
  const result = deploy('restart');
  assert.notEqual(result.status, 0);
  assert.equal(result.core, 'old-core');
  assert.equal(result.auth, 'old-auth');
  assert.match(result.stderr, /previous release failed to restart or pass health validation/);
  assert.doesNotMatch(result.stdout, /DEPLOYMENT_OK/);
});

for (const sameBuildPath of [false, true]) {
  test(`deploys a matching pair with live build path=${sameBuildPath}`, () => {
    const result = deploy('', sameBuildPath);
    assert.equal(result.status, 0, result.stderr);
    assert.equal(result.core, 'new-core');
    assert.equal(result.auth, 'new-auth');
    assert.equal(result.company, 'company-login');
    assert.equal(result.state, 'running');
    assert.deepEqual(result.actions, ['STOP', 'START:new-core:new-auth']);
    assert.match(result.stdout, /DEPLOYMENT_OK/);
  });
}
