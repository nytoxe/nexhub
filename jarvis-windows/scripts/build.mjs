// Assemble l'application dans dist/ (processus principal, voix, son et interface).
import { cpSync, mkdirSync, rmSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import esbuild from 'esbuild'

process.chdir(join(dirname(fileURLToPath(import.meta.url)), '..'))
rmSync('dist', { recursive: true, force: true })
mkdirSync('dist')
const common = { bundle: true, minify: true, sourcemap: false, logLevel: 'warning', legalComments: 'none' }
const node = { ...common, platform: 'node', format: 'cjs', target: 'node22', external: ['electron', 'sherpa-onnx-node'] }
const web = { ...common, platform: 'browser', format: 'iife', target: 'chrome130', define: { 'process.env.NODE_ENV': '"production"' } }
await Promise.all([
  esbuild.build({ ...node, entryPoints: { main: 'src/main/main.ts', voice: 'src/voice/worker.ts', preload: 'src/preload.ts', 'audio-preload': 'src/audio/preload.ts' }, outdir: 'dist' }),
  esbuild.build({ ...web, entryPoints: { ui: 'src/ui/main.tsx', audio: 'src/audio/audio.ts' }, outdir: 'dist', jsx: 'automatic', loader: { '.ttf': 'file' }, assetNames: 'fonts/[name]' }),
])
for (const f of ['src/ui/index.html', 'src/audio/audio.html', 'assets/icon.png']) cpSync(f, join('dist', f.split('/').at(-1)))
