#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const repositoryRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

export function declaredDependencies(pom) {
  const xml = pom.replace(/<!--[\s\S]*?-->/g, '');
  return [...xml.matchAll(/<dependency>\s*([\s\S]*?)<\/dependency>/g)]
    .map(([, body]) => ({
      group: body.match(/<groupId>\s*([^<]+)\s*<\/groupId>/)?.[1]?.trim(),
      artifact: body.match(/<artifactId>\s*([^<]+)\s*<\/artifactId>/)?.[1]?.trim(),
    }))
    .filter(dependency => dependency.group === 'io.framework')
    .map(dependency => dependency.artifact);
}

export function sourceViolations(source, module, rule, policy) {
  const violations = [];
  const imports = [...source.matchAll(/^import\s+(?:static\s+)?([\w.]+)(?:\.\*)?;/gm)]
    .map(match => match[1]);
  const forbidden = (prefixes) => imports.some(name => prefixes.some(prefix => name.startsWith(prefix)));
  if (rule.role === 'contracts' && forbidden([
    'org.springframework.', 'org.jooq.', 'io.framework.core.',
  ])) violations.push('ARCH-001: public contracts depend on implementation/framework infrastructure');
  if (module === 'framework-api') {
    const apiPackage = source.match(/^package\s+io\.framework\.api\.([\w]+)(?:\.[\w.]+)?;/m)?.[1];
    if (!policy.platformApiAllowedPackages.includes(apiPackage))
      violations.push(`ARCH-001: base API has undeclared package ${apiPackage}`);
    for (const domain of policy.prohibitedKernelBusinessDomains) {
      if (forbidden([`io.framework.api.${domain}.`]))
        violations.push(`ARCH-001: base API contains or references ${domain} business contracts`);
    }
  }
  if (rule.role === 'provider' && forbidden([
    'io.framework.core.', 'org.springframework.', 'org.jooq.', 'java.sql.', 'javax.sql.',
  ])) violations.push('ARCH-004: provider imports implementation or persistence infrastructure');
  if (rule.role === 'plugin') {
    if (forbidden(['io.framework.core.']))
      violations.push('ARCH-004: plugin imports kernel implementation');
    const ownPrefix = `io.framework.${rule.domain}.`;
    for (const name of imports) {
      if (name.startsWith('io.framework.') && !name.startsWith('io.framework.api.')
          && !name.startsWith('io.framework.core.') && !name.startsWith(ownPrefix))
        violations.push('ARCH-006: plugin imports another plugin implementation');
    }
    if (/^package\s+io\.framework\.api\./m.test(source) && forbidden(['org.springframework.', 'org.jooq.']))
      violations.push('ARCH-001: public plugin API depends on implementation infrastructure');
  }
  if (rule.role === 'kernel') {
    for (const domain of policy.prohibitedKernelBusinessDomains) {
      if (forbidden([`io.framework.core.${domain}.`, `io.framework.api.${domain}.`]))
        violations.push(`ARCH-002: kernel depends on business domain ${domain}`);
      if (source.includes(`"io.framework.${domain}"`))
        violations.push(`ARCH-002: kernel hardcodes business plugin ${domain}`);
    }
  }
  if (rule.role === 'host') {
    for (const domain of policy.prohibitedKernelBusinessDomains) {
      if (domain !== rule.domain && forbidden([`io.framework.core.${domain}.`]))
        violations.push(`ARCH-006: ${module} imports ${domain} host implementation`);
    }
  }
  if (rule.role === 'adapter' && forbidden(['io.framework.core.']))
    violations.push('ARCH-004: protocol adapter bypasses the public transport contract');
  if (rule.role !== 'generated-schema') {
    if (/\.get\(\s*"[A-Za-z_][\w]*"\s*,\s*[\w.]+\.class\s*\)/.test(source))
      violations.push('TYPE-002: result access uses a string column name instead of a typed field');
    const codes = 'ACTIVE|PENDING|DISABLED|FAILED|ARCHIVED|TOMBSTONED|STAGED|PROVISIONED|STARTED';
    if (new RegExp(`"(?:${codes})"\\.equals\\(|\\.equals\\("(?:${codes})"\\)`).test(source))
      violations.push('TYPE-001: fixed lifecycle status is compared as a literal');
  }
  return violations;
}

function javaFiles(directory) {
  if (!fs.existsSync(directory)) return [];
  return fs.readdirSync(directory, { recursive: true })
    .filter(file => file.endsWith('.java'))
    .map(file => path.join(directory, file));
}

export function checkRepository(root = repositoryRoot) {
  const policy = JSON.parse(fs.readFileSync(path.join(root, 'docs/engineering/module-boundaries.json'), 'utf8'));
  if (policy.schemaVersion !== 1) throw new Error('Unsupported module policy schemaVersion');
  const rootPom = fs.readFileSync(path.join(root, 'pom.xml'), 'utf8');
  const modules = [...rootPom.matchAll(/<module>\s*([^<]+)\s*<\/module>/g)]
    .map(match => match[1].trim());
  const failures = [];
  for (const module of modules) {
    const rule = policy.modules[module];
    if (!rule) {
      failures.push(`${module}: ARCH-007: module is missing from the dependency policy`);
      continue;
    }
    const baseline = path.join(root, module, policy.baselineFile);
    if (!fs.existsSync(baseline)) {
      failures.push(`${module}: missing ${policy.baselineFile}`);
    } else {
      const baselineText = fs.readFileSync(baseline, 'utf8');
      if (!baselineText.includes(`module: ${module}\n`) || !baselineText.includes('schema_version: 1'))
        failures.push(`${module}: baseline metadata does not identify the actual module`);
    }
    const pom = fs.readFileSync(path.join(root, module, 'pom.xml'), 'utf8');
    if (rule.role === 'acceptance') {
      for (const [, body] of pom.matchAll(/<dependency>([\s\S]*?)<\/dependency>/g)) {
        if (!/<scope>test<\/scope>/.test(body)) failures.push(`${module}: acceptance dependencies must be test scope`);
      }
    }
    if (rule.role === 'plugin') {
      for (const name of ['plugin.json', 'AI_CONTRACT.md', 'README.md']) {
        if (!fs.existsSync(path.join(root, module, 'src/main/resources/META-INF/framework', name)))
          failures.push(`${module}: missing packaged ${name}`);
      }
      for (const dependency of declaredDependencies(pom).filter(name => name.startsWith('framework-plugin-'))) {
        const foreign = policy.modules[dependency]?.domain;
        if (!foreign || !pom.includes(`<include>io/framework/api/${foreign}/**</include>`))
          failures.push(`${module}: foreign plugin dependency must package public API only: ${dependency}`);
      }
    }
    for (const dependency of declaredDependencies(pom)) {
      if (!rule.allowedInternalDependencies.includes(dependency))
        failures.push(`${module}: forbidden dependency ${dependency}`);
    }
    const sources = javaFiles(path.join(root, module, 'src/main/java'));
    if (rule.role === 'assembly' && sources.some(file => !file.endsWith('/FrameworkCoreApplication.java')))
      failures.push(`${module}: ARCH-003: assembly contains production implementation classes`);
    if (rule.role === 'schema-history' && sources.length)
      failures.push(`${module}: historical schema resources must not contain Java implementations`);
    for (const file of sources) {
      const source = fs.readFileSync(file, 'utf8');
      if (rule.role === 'kernel') {
        const javaPackage = source.match(/^package\s+io\.framework\.core\.([\w]+)(?:\.[\w.]+)?;/m)?.[1];
        if (!policy.kernelAllowedPackages.includes(javaPackage))
          failures.push(`${path.relative(root, file)}: ARCH-002: undeclared kernel package ${javaPackage}`);
      }
      if (rule.role === 'generated-schema' && /FwPlugin(?:Ai|Device|Event|Integration|Messaging|Organization|Payment|Reporting|Scheduler|Search|Storage|Workflow)/.test(source))
        failures.push(`${path.relative(root, file)}: ARCH-008: platform schema contains plugin business tables`);
      for (const violation of sourceViolations(source, module, rule, policy))
        failures.push(`${path.relative(root, file)}: ${violation}`);
    }
  }
  for (const module of Object.keys(policy.modules)) {
    if (!modules.includes(module)) failures.push(`${module}: stale module policy entry`);
  }
  return { failures, moduleCount: modules.length };
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  const result = checkRepository();
  if (result.failures.length) {
    process.stderr.write(result.failures.join('\n') + '\n');
    process.exitCode = 1;
  } else {
    process.stdout.write(`Code standards passed: ${result.moduleCount} module baselines and dependency/source boundaries.\n`);
  }
}
