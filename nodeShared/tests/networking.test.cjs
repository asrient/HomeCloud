const assert = require('node:assert/strict');
const os = require('node:os');
const dgram = require('node:dgram');
const { once } = require('node:events');
const { randomBytes } = require('node:crypto');
const { test } = require('node:test');
const NodeWebcInterface = require('../dist/webcInterface').default;
const { Datagram_ } = require('../dist/netCompat');
const { UdpConnection } = require('../../appShared/dist/webcInterface');
const { NetService } = require('../../appShared/dist/netService');
const { ConnectionType } = require('../../appShared/dist/types');

function setModules(t, modules) {
    const previous = global.modules;
    global.modules = modules;
    t.after(() => {
        global.modules = previous;
    });
}

test('LAN address discovery uses OS interfaces even when no private IPv4 address is available', async t => {
    setModules(t, {
        getLocalServiceController() {
            assert.fail('IP discovery must not depend on another connection interface');
        },
    });
    const iface = new NodeWebcInterface();
    const interfaces = t.mock.method(os, 'networkInterfaces', () => ({
        loopback: [{ family: 'IPv4', internal: true, address: '127.0.0.1' }],
        lan: [
            { family: 'IPv4', internal: false, address: '192.168.1.10' },
            { family: 'IPv6', internal: false, address: 'fe80::1' },
            { family: 'IPv4', internal: false, address: '203.0.113.1' },
        ],
    }));
    assert.deepEqual(await iface.getLocalAddresses(), ['192.168.1.10']);

    interfaces.mock.mockImplementation(() => ({}));
    assert.deepEqual(await iface.getLocalAddresses(), []);
});

test('LAN UDP setup reports IP discovery errors and closes the socket', async t => {
    const error = new Error('IP discovery failed');
    const onError = t.mock.fn();
    const close = t.mock.fn();
    t.mock.method(console, 'error', () => {});
    const connection = new UdpConnection({
        dgram: { close },
        pin: 'lan-test',
        serverAddress: '127.0.0.1',
        serverPort: 9669,
        getLocalAddresses: async () => { throw error; },
        onError,
    });

    assert.equal(await connection.switchToLocalNetwork(), false);
    assert.equal(connection.isConnectionTerminated(), true);
    assert.equal(close.mock.callCount(), 1);
    assert.equal(onError.mock.calls[0].arguments[0], error.message);
});

test('failed UDP candidates reject without waiting for another transport', { timeout: 1000 }, async t => {
    setModules(t, {
        getLocalServiceController() {
            assert.fail('Networking must not read connection preferences');
        },
    });
    t.mock.method(console, 'error', () => {});
    const iface = {
        onIncomingConnection() {},
        onCandidateAvailable() {},
        async start() {},
        async stop() {},
        isActive: () => true,
        getCandidates: async fingerprint => [{ fingerprint, connectionType: ConnectionType.WEB }],
        connect: async () => { throw new Error('UDP is unreachable'); },
    };
    const net = new NetService();
    net.init(new Map([[ConnectionType.WEB, iface]]));
    await net.start();
    t.after(() => net.stop());

    await assert.rejects(net.getRemoteServiceController('test-peer'), /ERR_CONNECTION_FAILED/);
});

test('LAN fallback transfers data directly over UDP without another connection interface', { timeout: 5000 }, async t => {
    const broker = dgram.createSocket('udp4');
    const connections = new Map();
    const localPeers = new Map();
    let brokerPackets = 0;
    setModules(t, {
        config: { IS_DEV: false },
        getLocalServiceController: () => ({
            account: {
                async requestWebcLocal(pin, addresses, port) {
                    localPeers.set(pin, { addresses, port });
                    if (localPeers.size !== 2) return;
                    for (const [ownPin, connection] of connections) {
                        const otherPin = ownPin === 'peer-a' ? 'peer-b' : 'peer-a';
                        const peer = localPeers.get(otherPin);
                        connection.addPeerDetails(peer.addresses, peer.port);
                    }
                },
            },
        }),
    });
    t.after(async () => {
        for (const connection of connections.values()) connection.terminate();
        await new Promise(resolve => broker.close(resolve));
    });
    const registrations = new Map();
    broker.on('message', (message, remote) => {
        brokerPackets++;
        const pin = message.toString().slice('PIN='.length);
        registrations.set(pin, remote);
        if (registrations.size === 1) {
            broker.send('PIN_ACK', remote.port, remote.address);
        } else {
            for (const [peerPin, peer] of registrations) {
                broker.send('ERROR=ERR_LOCAL_NET', peer.port, peer.address);
                // The broker also notifies both peers through signaling after PIN_ACK.
                setImmediate(() => connections.get(peerPin).switchToLocalNetwork());
            }
        }
    });
    broker.bind(0, '127.0.0.1');
    await once(broker, 'listening');
    const ready = [];
    for (const pin of ['peer-a', 'peer-b']) {
        const socket = new Datagram_();
        await socket.bind(0, '127.0.0.1');
        ready.push(new Promise((resolve, reject) => {
            const connection = new UdpConnection({
                dgram: socket,
                pin,
                serverAddress: '127.0.0.1',
                serverPort: broker.address().port,
                // Loopback keeps the real-socket test independent of the host's LAN.
                getLocalAddresses: async () => ['127.0.0.1'],
                onConnected: resolve,
                onError: reject,
            });
            connections.set(pin, connection);
        }));
    }
    for (const connection of connections.values()) connection.startConnection();
    const [a, b] = await Promise.all(ready);
    assert.equal(localPeers.size, 2);

    function receive(peer, expectedLength) {
        return new Promise((resolve, reject) => {
            const chunks = [];
            let length = 0;
            peer.onClose = reject;
            peer.onMessage = chunk => {
                chunks.push(Buffer.from(chunk));
                length += chunk.length;
                if (length > expectedLength) reject(new Error('Unexpected extra bytes'));
                else if (length === expectedLength) resolve(Buffer.concat(chunks));
            };
        });
    }

    const payloadA = randomBytes(128 * 1024);
    const payloadB = randomBytes(128 * 1024);
    const receivedA = receive(a, payloadB.length);
    const receivedB = receive(b, payloadA.length);
    const before = brokerPackets;
    await Promise.all([a.send(payloadA), b.send(payloadB)]);
    const [atA, atB] = await Promise.all([receivedA, receivedB]);
    assert.deepEqual(atA, payloadB);
    assert.deepEqual(atB, payloadA);
    assert.equal(brokerPackets, before, 'payload must not pass through the broker');
});
