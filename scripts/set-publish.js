// Pointe les mises à jour (electron-builder / electron-updater) vers le dépôt GitHub du projet.
// Source : GITHUB_REPOSITORY (GitHub Actions) sinon le remote "origin" de git.
const fs = require('fs')
const { execSync } = require('child_process')

let slug = process.env.GITHUB_REPOSITORY
if (!slug) {
  try {
    const url = execSync('git remote get-url origin', { stdio: ['ignore', 'pipe', 'ignore'] }).toString().trim()
    const m = url.match(/github\.com[:/]([^/]+)\/(.+?)(\.git)?$/)
    if (m) slug = `${m[1]}/${m[2]}`
  } catch {}
}
if (!slug) { console.log('[publish] Aucun dépôt GitHub détecté : ce build ne recevra pas de mises à jour.'); process.exit(0) }

const [owner, repo] = slug.split('/')
const p = JSON.parse(fs.readFileSync('package.json', 'utf8'))
const cur = (p.build.publish || [])[0] || {}
if (cur.owner === owner && cur.repo === repo) process.exit(0)
p.build.publish = [{ provider: 'github', owner, repo, releaseType: 'release' }]
fs.writeFileSync('package.json', JSON.stringify(p, null, 2) + '\n')
console.log(`[publish] Mises à jour liées à github.com/${owner}/${repo}`)
