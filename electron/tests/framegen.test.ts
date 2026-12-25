import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { createHash } from 'node:crypto'
import { buildArgs, defaultFrameGen, mergeConfig, reduce, Status, validHwnd } from '../framegen'

test('la configuration ignore les valeurs invalides ou inconnues', () => {
  const d = defaultFrameGen()
  assert.deepEqual(mergeConfig(d, { mult: 7, gpu: 'voodoo', mode: '--always', quality: null, osd: 'oui', __proto__: { x: 1 }, toString: 'x' }), d)
  assert.deepEqual(mergeConfig(d, { mult: 6, gpu: 'amd', mode: 'inter' }), { ...d, mult: 6, gpu: 'amd', mode: 'inter' })
  assert.deepEqual(mergeConfig(undefined as never, null), d)
})
test('arguments du moteur', () => {
  assert.deepEqual(buildArgs({ ...defaultFrameGen(), gpu: 'amd', mult: 4 }, 1234).slice(0, 9), ['--parent', '--hwnd', '1234', '--mult', '4', '--mode', 'extra', '--gpu', 'amd'])
  assert.ok(buildArgs(defaultFrameGen(), null).includes('--foreground'))
  for (const v of ['12', -1, 0, 1.5, NaN, null]) assert.equal(validHwnd(v), false)
})
test('messages du moteur', () => {
  let s: Status = { running: true, phase: 'starting' }
  s = reduce(s, '{"type":"started","title":"Jeu","gpu":"RX","hz":144,"note":""}'); s = reduce(s, 'illisible'); s = reduce(s, '{"type":"stats","base":30,"out":60}')
  assert.equal(s.phase, 'active'); assert.equal(s.stats?.out, 60); assert.equal(s.gpu, 'RX'); assert.equal(s.note, undefined)
  s = reduce(s, '{"type":"paused"}'); assert.equal(s.phase, 'paused'); assert.equal(s.stats, undefined)
  assert.equal(reduce(s, '{"type":"error","message":"non"}').error, 'non')
})
test('le moteur livré est présent et ses shaders sont à jour', () => {
  const r = path.join(__dirname, '../../native/framegen'); assert.ok(fs.statSync(path.join(r, 'bin/nexhub-framegen.exe')).size > 100000)
  assert.equal(createHash('sha256').update(fs.readFileSync(path.join(r, 'src/shaders.hlsl'), 'utf8').replace(/\r\n/g, '\n')).digest('hex'), fs.readFileSync(path.join(r, 'src/cso/source.sha256'), 'utf8').trim())
})
