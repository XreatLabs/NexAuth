// A pre-26.4 client doing the RSA online-mode login, which ViaBackwards translates.
// args: serverPort sessionPort name [clientVersion]
import { createRequire } from 'module';

// The bot dependencies installed by tools/test-env/setup.sh.
const require = createRequire(new URL('../../run/bot/package.json', import.meta.url));
const mc = require('minecraft-protocol');

const [port, sessionPort, name, version = '26.1'] = process.argv.slice(2);
const profile = { id: '11111111111111111111111111111111', name };

const client = mc.createClient({
  host: '127.0.0.1',
  port: Number(port),
  username: name,
  version,
  sessionServer: `http://127.0.0.1:${sessionPort}`,
  auth: (client, options) => {
    client.session = { accessToken: 'x', selectedProfile: profile };
    client.username = name;
    client.uuid = '11111111-1111-1111-1111-111111111111';
    options.accessToken = 'x';
    options.haveCredentials = true;
    options.connect(client);
  },
});

const done = (code, text) => {
  console.log(text);
  process.exit(code);
};
client.on('login', () => setTimeout(() => done(0, 'RESULT OK reached play state'), 2000));
client.on('disconnect', (p) => done(3, 'RESULT DISCONNECT ' + JSON.stringify(p)));
client.on('kick_disconnect', (p) => done(3, 'RESULT KICK ' + JSON.stringify(p)));
client.on('error', (e) => done(1, 'RESULT ERROR ' + e.message));
client.on('end', (r) => done(1, 'RESULT END ' + r));
setTimeout(() => done(2, 'RESULT TIMEOUT'), 20000);
