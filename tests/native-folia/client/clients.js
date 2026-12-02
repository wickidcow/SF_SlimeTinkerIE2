'use strict'

const mc = require('minecraft-protocol')
const port = Number(process.argv[2])
if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('Invalid local test port')
const clients = []
let stopping = false
for (const username of ['TinkerProbeA', 'TinkerProbeB']) {
  const client = mc.createClient({
    host: '127.0.0.1', port, username, version: '26.1', auth: 'offline',
    disableChatSigning: true, clientSettings: { viewDistance: 2, enableServerListing: false }
  })
  clients.push(client)
  client.on('login', () => console.log(`NATIVE_CLIENT_LOGIN ${username}`))
  client.on('position', packet => {
    client.write('teleport_confirm', { teleportId: packet.teleportId })
    // The server owns movement in these integration fixtures. Only acknowledge
    // positions; no client-side inventory or control simulation is assumed.
  })
  client.on('error', error => { console.error(`NATIVE_CLIENT_ERROR ${username}`, error); process.exitCode = 1 })
  client.on('end', reason => {
    if (!stopping) { console.error(`NATIVE_CLIENT_ENDED ${username}: ${reason}`); process.exitCode = 1 }
  })
  client.on('kick_disconnect', packet => console.error(`NATIVE_CLIENT_KICK ${username}`, JSON.stringify(packet)))
}
function stop() {
  stopping = true
  for (const client of clients) client.end('Disposable fixture completed')
  setTimeout(() => process.exit(0), 250).unref()
}
process.on('SIGTERM', stop)
process.on('SIGINT', stop)
