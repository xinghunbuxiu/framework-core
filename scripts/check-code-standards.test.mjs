import assert from 'node:assert/strict';
import test from 'node:test';
import { declaredDependencies, sourceViolations } from './check-code-standards.mjs';

const policy = {
  prohibitedKernelBusinessDomains: ['payment', 'integration'],
  platformApiAllowedPackages: ['app', 'gate', 'node', 'plugin', 'secret', 'security'],
};

test('rejects a new business implementation or owner hardcoded into the kernel', () => {
  assert.equal(sourceViolations(
    'import io.framework.core.payment.PaymentAccountService;\nclass Example {}',
    'framework-kernel', { role: 'kernel' }, policy).length, 1);
  assert.equal(sourceViolations(
    'class Example { String owner = "io.framework.payment"; }',
    'framework-kernel', { role: 'kernel' }, policy).length, 1);
});

test('base API cannot absorb a plugin business contract', () => {
  assert.equal(sourceViolations('package io.framework.api.payment;\npublic interface Account {}',
    'framework-api', { role: 'contracts' }, policy).length, 1);
  assert.deepEqual(sourceViolations('package io.framework.api.payment;\npublic interface Account {}',
    'framework-plugin-payment', { role: 'plugin', domain: 'payment' }, policy), []);
});

test('base API rejects a new business package even when its name was never catalogued', () => {
  assert.match(sourceViolations('package io.framework.api.futurebusiness;\npublic interface Order {}',
    'framework-api', { role: 'contracts' }, policy)[0], /undeclared package/);
});

test('rejects string result reads and permits Schema field declarations', () => {
  assert.match(sourceViolations(
    'row.get("namespace", String.class)', 'example', { role: 'host', domain: 'payment' }, policy)[0], /TYPE-002/);
  assert.deepEqual(sourceViolations(
    'row.get(type.NAMESPACE); String schema = "namespace";',
    'example', { role: 'host', domain: 'payment' }, policy), []);
});

test('rejects cross-plugin implementation imports but permits public API and private persistence', () => {
  assert.equal(sourceViolations('import io.framework.integration.internal.IntegrationConnectionService;',
    'framework-plugin-payment', { role: 'plugin', domain: 'payment' }, policy).length, 1);
  assert.deepEqual(sourceViolations('import io.framework.api.integration.IntegrationConnectionLookup;',
    'framework-plugin-payment', { role: 'plugin', domain: 'payment' }, policy), []);
  assert.deepEqual(sourceViolations('import org.jooq.DSLContext;',
    'framework-plugin-payment', { role: 'plugin', domain: 'payment' }, policy), []);
  assert.equal(sourceViolations('import io.framework.core.node.NodeService;',
    'framework-plugin-payment', { role: 'plugin', domain: 'payment' }, policy).length, 1);
});

test('does not mistake parent declarations or commented dependencies for dependencies', () => {
  assert.deepEqual(declaredDependencies(`
    <parent><groupId>io.framework</groupId><artifactId>framework-parent</artifactId></parent>
    <!-- <dependency><groupId>io.framework</groupId><artifactId>ignored</artifactId></dependency> -->
    <dependency><groupId>io.framework</groupId><artifactId>framework-api</artifactId></dependency>`),
  ['framework-api']);
});
