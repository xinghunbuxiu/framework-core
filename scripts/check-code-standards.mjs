#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const repositoryRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

export function dependencyDeclarations(pom) {
  const xml = pom.replace(/<!--[\s\S]*?-->/g, '');
  return [...xml.matchAll(/<dependency>\s*([\s\S]*?)<\/dependency>/g)]
    .map(([, body]) => ({
      group: body.match(/<groupId>\s*([^<]+)\s*<\/groupId>/)?.[1]?.trim(),
      artifact: body.match(/<artifactId>\s*([^<]+)\s*<\/artifactId>/)?.[1]?.trim(),
      scope: body.match(/<scope>\s*([^<]+)\s*<\/scope>/)?.[1]?.trim() ?? 'compile',
      optional: /<optional>\s*true\s*<\/optional>/.test(body),
      excludesTransitively: /<exclusion>\s*<groupId>\s*\*\s*<\/groupId>\s*<artifactId>\s*\*\s*<\/artifactId>\s*<\/exclusion>/.test(body),
    }))
    .filter(dependency => dependency.group === 'io.framework');
}

export function declaredDependencies(pom) {
  return dependencyDeclarations(pom).map(dependency => dependency.artifact);
}

export function pluginDependencyViolations(pom, policy) {
  const violations = [];
  const xml = pom.replace(/<!--[\s\S]*?-->/g, '');
  const filters = [...xml.matchAll(/<filter>\s*([\s\S]*?)<\/filter>/g)].map(match => match[1]);
  for (const dependency of dependencyDeclarations(pom)) {
    if (dependency.artifact === 'framework-api' && dependency.scope !== 'provided')
      violations.push('ARCH-004: platform API must be provided by the platform');
    if (!dependency.artifact?.startsWith('framework-plugin-')) continue;
    if (!dependency.optional || !dependency.excludesTransitively)
      violations.push(`ARCH-006: ${dependency.artifact} must be optional and exclude all transitive dependencies`);
    const domain = policy.modules[dependency.artifact]?.domain;
    const filter = filters.find(body => body.includes(`<artifact>io.framework:${dependency.artifact}</artifact>`));
    const includes = filter ? [...filter.matchAll(/<include>\s*([^<]+)\s*<\/include>/g)].map(match => match[1]) : [];
    if (!domain || includes.length !== 1 || includes[0] !== `io/framework/api/${domain}/**`)
      violations.push(`ARCH-006: ${dependency.artifact} must package exactly its public API subtree`);
  }
  return violations;
}

// Ignore comments and text literals for Java type references; keep source line boundaries for package/import rules.
function javaCode(source, keepStrings = false) {
  return source.replace(/"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\/\*[\s\S]*?\*\/|\/\/[^\r\n]*/g,
    token => keepStrings && !token.startsWith('/') ? token : token.replace(/[^\r\n]/g, ' '));
}

export function sourceViolations(source, module, rule, policy) {
  const violations = [];
  const code = javaCode(source);
  const imports = [...code.matchAll(/^import\s+(?:static\s+)?([\w.]+)(?:\.\*)?;/gm)]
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
  if (rule.role === 'plugin' || rule.role === 'startup-plugin') {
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
    const implementationCode = code.replace(/^import[^;]+;/gm, '');
    const references = [...implementationCode.matchAll(/\bio\.framework\.([a-z]\w*)\./g)].map(match => match[1]);
    if (references.some(domain => domain !== 'api' && domain !== rule.domain && domain !== 'core')
        || /\bio\.framework\.core\./.test(code) && !forbidden(['io.framework.core.']))
      violations.push('ARCH-006: plugin uses a fully qualified foreign implementation');
    const tableNames = [...javaCode(source, true).matchAll(/(?:DSL\.)?(?:name|table)\(\s*"(fw_[a-z0-9_]+)"/g)].map(match => match[1]);
    const prefix = rule.tablePrefix ?? `fw_plugin_${rule.domain}`;
    if (tableNames.some(name => name !== prefix && !name.startsWith(`${prefix}_`)
        && !(rule.publishedPlatformProjections ?? []).includes(name)))
      violations.push('ARCH-008: plugin references a table outside its declared ownership');
  }
  if (rule.role === 'kernel') {
    const platformPluginTables = new Set(['fw_plugin_installation', 'fw_plugin_node_binding', 'fw_plugin_publisher_key', 'fw_plugin_service_grant']);
    for (const [, table] of javaCode(source, true).matchAll(/(?:DSL\.)?(?:name|table)\(\s*"(fw_[a-z0-9_]+)"/g)) {
      if (table.startsWith('fw_auth_') || table.startsWith('fw_plugin_') && !platformPluginTables.has(table))
        violations.push(`ARCH-002: kernel references plugin-owned table ${table}`);
    }
    for (const [, domain] of code.matchAll(/\bio\.framework\.api\.([a-z]\w*)\./g)) {
      if (!policy.platformApiAllowedPackages.includes(domain))
        violations.push(`ARCH-002: kernel references plugin-owned API ${domain}`);
    }
    if ([...code.matchAll(/\bio\.framework\.([a-z]\w*)\./g)]
        .some(([, domain]) => domain !== 'api' && domain !== 'core'))
      violations.push('ARCH-002: kernel references a plugin implementation');
    for (const domain of policy.prohibitedKernelBusinessDomains) {
      if (forbidden([`io.framework.core.${domain}.`, `io.framework.api.${domain}.`]))
        violations.push(`ARCH-002: kernel depends on business domain ${domain}`);
      if (source.includes(`"io.framework.${domain}"`))
        violations.push(`ARCH-002: kernel hardcodes business plugin ${domain}`);
    }
  }
  if (rule.role === 'adapter' && forbidden(['io.framework.core.']))
    violations.push('ARCH-004: protocol adapter bypasses the public transport contract');
  if (rule.role !== 'generated-schema') {
    if (/^import\s+(?:static\s+)?[\w.]+\.\*;/m.test(code))
      violations.push('TYPE-006: handwritten production code must use explicit imports');
    if (/\.get\(\s*"[A-Za-z_][\w]*"\s*,\s*[\w.]+\.class\s*\)/.test(source))
      violations.push('TYPE-002: result access uses a string column name instead of a typed field');
    const codes = 'ACTIVE|PENDING|DISABLED|FAILED|ARCHIVED|TOMBSTONED|STAGED|PROVISIONED|STARTED';
    if (new RegExp(`"(?:${codes})"\\.equals\\(|\\.equals\\("(?:${codes})"\\)`).test(source))
      violations.push('TYPE-001: fixed lifecycle status is compared as a literal');
  }
  return violations;
}

export function moduleDocumentationViolations(readme) {
  if (readme == null) return ['DOC-001: missing module-root README.md'];
  const violations = [];
  if (!/^#\s+\S/m.test(readme) || !/^##\s+\S/m.test(readme))
    violations.push('DOC-001: README must describe the module with a title and sections');
  if (!/\]\(CODE_BASELINE\.md\)/.test(readme))
    violations.push('DOC-001: README must link to its own CODE_BASELINE.md');
  if (!/\]\(\.\.\/docs\/engineering\/CODE_STANDARDS\.md\)/.test(readme))
    violations.push('DOC-001: README must link to repository coding standards');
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
  // The static console is not a Maven module but has the same documentation obligation.
  for (const module of [...modules, 'framework-test-console']) {
    const readme = path.join(root, module, 'README.md');
    for (const violation of moduleDocumentationViolations(fs.existsSync(readme) ? fs.readFileSync(readme, 'utf8') : null))
      failures.push(`${module}: ${violation}`);
  }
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
      if (!baselineText.includes(`role: ${rule.role}\n`)) failures.push(`${module}: baseline role disagrees with module policy`);
      const declared = baselineText.match(/^allowed_internal_dependencies:\s*(\[[^\n]*\])/m)?.[1];
      if (!declared || JSON.stringify(JSON.parse(declared).slice().sort()) !== JSON.stringify(rule.allowedInternalDependencies.slice().sort()))
        failures.push(`${module}: baseline dependencies disagree with module policy`);
    }
    const pom = fs.readFileSync(path.join(root, module, 'pom.xml'), 'utf8');
    if (!['contracts', 'generated-schema', 'kernel', 'assembly', 'adapter', 'provider', 'plugin', 'startup-plugin', 'schema-history', 'acceptance'].includes(rule.role))
      failures.push(`${module}: undeclared module role ${rule.role}`);
    if (rule.role === 'acceptance') {
      for (const [, body] of pom.matchAll(/<dependency>([\s\S]*?)<\/dependency>/g)) {
        if (!/<scope>test<\/scope>/.test(body)) failures.push(`${module}: acceptance dependencies must be test scope`);
      }
    }
    if (rule.role === 'plugin' || rule.role === 'startup-plugin') {
      const manifest = rule.role === 'startup-plugin' ? 'platform-plugin.json' : 'plugin.json';
      for (const name of [manifest, 'AI_CONTRACT.md', 'README.md']) {
        if (!fs.existsSync(path.join(root, module, 'src/main/resources/META-INF/framework', name)))
          failures.push(`${module}: missing packaged ${name}`);
      }
      for (const violation of pluginDependencyViolations(pom, policy)) failures.push(`${module}: ${violation}`);
      if (rule.role === 'startup-plugin') {
        const provider = path.join(root, module, 'src/main/resources/META-INF/services/io.framework.api.plugin.FrameworkPluginProvider');
        const configuration = path.join(root, module, 'src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports');
        if (fs.existsSync(provider) || !fs.existsSync(configuration))
          failures.push(`${module}: startup plugins require startup discovery and must not expose a hot-install provider`);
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
      const javaPackage = javaCode(source).match(/^package\s+([\w.]+);/m)?.[1];
      if (!javaPackage || !file.endsWith(path.join(javaPackage.replaceAll('.', '/'), path.basename(file))))
        failures.push(`${path.relative(root, file)}: Java package does not match physical source ownership`);
      if (rule.role === 'kernel') {
        const javaPackage = source.match(/^package\s+io\.framework\.core\.([\w]+)(?:\.[\w.]+)?;/m)?.[1];
        if (!policy.kernelAllowedPackages.includes(javaPackage))
          failures.push(`${path.relative(root, file)}: ARCH-002: undeclared kernel package ${javaPackage}`);
      }
      if (rule.role === 'generated-schema' && /FwAuth(?!z)|FwPlugin(?:Ai|Device|Event|Integration|Messaging|Organization|Payment|Reporting|Scheduler|Search|Storage|Workflow)/.test(source))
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
