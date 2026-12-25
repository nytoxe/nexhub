import test from 'node:test'
import assert from 'node:assert/strict'
import { ALLOWED_ACTIONS, assertAllowedAction, assertTempPath, GuardError, isProtectedProcess } from '../booster/guard'
import { buildPlan, LEVEL, ModeId } from '../booster/modes'
import { parsePing } from '../booster/system'

test('les processus critiques, sécurité, launchers et anti-triche sont protégés', () => {
  for (const n of ['svchost', 'lsass.exe', 'MsMpEng', 'csrss', 'explorer', 'Steam', 'EasyAntiCheat', 'NvContainer', 'nexhub', 'avgsvc'])
    assert.equal(isProtectedProcess(n).blocked, true, n)
})
test('un processus du dossier Windows est protégé, une appli utilisateur non', () => {
  assert.equal(isProtectedProcess('foo', 'C:\\Windows\\System32\\foo.exe', 'C:\\Windows').blocked, true)
  assert.equal(isProtectedProcess('discord', 'C:\\Users\\a\\AppData\\Local\\Discord\\discord.exe', 'C:\\Windows').blocked, false)
})
test('toute action hors liste blanche est bloquée', () => {
  for (const k of ['disable-defender', 'delete-system-file', 'registry-write', 'stop-service', 'kill-force', 'disable-firewall', 'disable-windows-update'])
    assert.throws(() => assertAllowedAction(k), GuardError)
  for (const k of ALLOWED_ACTIONS) assert.doesNotThrow(() => assertAllowedAction(k))
})
test('le nettoyage refuse les chemins hors Temp et les racines', () => {
  assert.doesNotThrow(() => assertTempPath('/tmp/a/b.txt', ['/tmp']))
  assert.throws(() => assertTempPath('/tmp/../etc/passwd', ['/tmp']), GuardError)
  assert.throws(() => assertTempPath('/home/x', ['/tmp']), GuardError)
  assert.throws(() => assertTempPath('/x', ['/']), GuardError)
})
test('les plans ne contiennent que des actions autorisées et respectent les niveaux', () => {
  const ctx = { temp: { bytes: 5e6, files: 10 }, startup: [{ scope: 'HKCU:' as const, name: 'App', command: 'x', disabled: false, canToggle: true }],
    procs: [{ name: 'chrome', pids: [1], ramMB: 900, kind: 'app' as const, path: 'C:\\x\\chrome.exe', title: 'Chrome' }, { name: 'svchost', pids: [2], ramMB: 900, kind: 'protected' as const }], powerGuid: 'a'.repeat(36), admin: false }
  for (const m of Object.keys(LEVEL) as ModeId[]) for (const it of buildPlan(m, ctx)) assert.doesNotThrow(() => assertAllowedAction(it.kind))
  assert.ok(!buildPlan('minimal', ctx).some(i => i.kind === 'close-process' || i.kind === 'startup-disable'))
  assert.ok(buildPlan('standard', ctx).some(i => i.id === 'close:chrome'))
  assert.ok(!buildPlan('ultra', ctx).some(i => i.id === 'close:svchost'))
  assert.ok(!buildPlan('standard', ctx).some(i => i.kind === 'power-plan'))
  assert.ok(buildPlan('extreme', ctx).some(i => i.kind === 'restore-point' && !i.checked))
  assert.ok(buildPlan('extreme', ctx).filter(i => i.kind === 'close-process').every(i => !i.checked)) // jamais coché par défaut
})
test('parsePing', () => {
  const r = parsePing('Reply from 1.1.1.1: bytes=32 time=12ms TTL=57\nReply from 1.1.1.1: bytes=32 time<1ms TTL=57\nRequest timed out.\n', 4)
  assert.equal(r.received, 2); assert.equal(r.lossPct, 50); assert.equal(r.avgMs, 7)
})
