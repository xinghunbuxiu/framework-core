import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const helper = fileURLToPath(new URL('./startup-plugin-artifacts.sh', import.meta.url));

function invoke(script, core, backup, extra = {}) {
  return spawnSync('bash', ['-c', `source "$1"\n${script}`, '--', helper], {
    encoding: 'utf8',
    env: { ...process.env, FRAMEWORK_CORE_STARTUP_PLUGIN_DIR: '', TEST_CORE: core, TEST_BACKUP: backup, ...extra },
  });
}

test('restores the paired startup release and removes files introduced by the failed release', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'framework-plugin-pair-'));
  try {
    const core = path.join(directory, 'core.jar');
    const backup = path.join(directory, 'backup', 'core.jar');
    const plugins = path.join(directory, 'startup-plugins');
    fs.mkdirSync(plugins);
    fs.chmodSync(plugins, 0o750);
    fs.writeFileSync(path.join(plugins, 'authentication.jar'), 'old-authentication');
    fs.writeFileSync(path.join(plugins, 'company-login.jar'), 'company-login');
    const saved = invoke('backup_startup_plugins "$TEST_CORE" "$TEST_BACKUP"', core, backup);
    assert.equal(saved.status, 0, saved.stderr);
    fs.writeFileSync(path.join(plugins, 'authentication.jar'), 'new-authentication');
    fs.writeFileSync(path.join(plugins, 'unrelated-new.jar'), 'new');
    const restored = invoke('restore_startup_plugins "$TEST_CORE" "$TEST_BACKUP"', core, backup);
    assert.equal(restored.status, 0, restored.stderr);
    assert.deepEqual(fs.readdirSync(plugins).sort(), ['authentication.jar', 'company-login.jar']);
    assert.equal(fs.readFileSync(path.join(plugins, 'authentication.jar'), 'utf8'), 'old-authentication');
    assert.equal(fs.statSync(plugins).mode & 0o777, 0o750);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('legacy Core backups restore an empty startup directory without carrying new authentication into the old runtime', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'framework-plugin-legacy-'));
  try {
    const core = path.join(directory, 'core.jar');
    const plugins = path.join(directory, 'startup-plugins');
    fs.mkdirSync(plugins);
    fs.writeFileSync(path.join(plugins, 'authentication.jar'), 'new');
    const result = invoke('restore_startup_plugins "$TEST_CORE" "$TEST_BACKUP"', core, path.join(directory, 'legacy.jar'));
    assert.equal(result.status, 0, result.stderr);
    assert.deepEqual(fs.readdirSync(plugins), []);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('rejects the filesystem root as a startup plugin directory', () => {
  const result = invoke('startup_plugin_directory "$TEST_CORE"', '/tmp/core.jar', '/tmp/backup.jar', {
    FRAMEWORK_CORE_STARTUP_PLUGIN_DIR: '/',
  });
  assert.equal(result.status, 2);
});
