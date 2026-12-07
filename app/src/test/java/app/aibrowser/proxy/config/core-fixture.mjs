import net from 'node:net';
import tls from 'node:tls';
import http2 from 'node:http2';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import assert from 'node:assert/strict';
import {once} from 'node:events';
import {spawn, execFileSync} from 'node:child_process';
import {setTimeout as delay} from 'node:timers/promises';

const [binary, geo] = process.argv.slice(2);
assert.match(execFileSync(binary,['version'],{encoding:'utf8'}), /Xray 26\.10\.31 .*a4a3dff/);
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'aibrowser-config-fixture-'));
const servers = [], processes = new Set();
function cleanup() {
    for (const p of processes) p.kill('SIGKILL');
    for (const server of servers) server.close();
    fs.rmSync(dir, {recursive:true,force:true});
}
process.on('exit', cleanup);
process.on('SIGTERM', () => process.exit(1));

async function listen(handler) {
    const server = net.createServer(socket => {
        socket.on('error', () => {});
        handler?.(socket)?.catch(() => socket.destroy());
    });
    servers.push(server);
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    return server;
}
async function freePort() {
    const s = await listen();
    const port = s.address().port;
    await new Promise(resolve => s.close(resolve));
    return port;
}
function exact(socket) {
    const iterator = socket[Symbol.asyncIterator]();
    let pending = Buffer.alloc(0);
    return async n => {
        while (pending.length < n) {
            const {value,done} = await iterator.next();
            if (done) throw Error('EOF');
            pending = Buffer.concat([pending,value]);
        }
        const data = pending.subarray(0,n);
        pending = pending.subarray(n);
        return data;
    };
}

try {
    const keyFile = path.join(dir,'key.pem'), certFile = path.join(dir,'cert.pem');
    execFileSync('openssl',['req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=localhost',
        '-keyout',keyFile,'-out',certFile],{stdio:'ignore'});
    const cert = fs.readFileSync(certFile,'utf8'), key = fs.readFileSync(keyFile,'utf8');
    const peerTargets = [];
    const peerServer = await listen(async s => {
        const read = exact(s);
        const greeting = await read(2);
        await read(greeting[1]);
        s.write(Buffer.from([5,0]));
        const req = await read(4);
        const target = req[3] === 3 ? (await read((await read(1))[0])).toString() : [...await read(4)].join('.');
        await read(2);
        peerTargets.push(target);
        s.write(Buffer.from([5,0,0,1,127,0,0,1,0,1]));
        await read(1);
        s.end('P');
    });
    const directServer = await listen(async s => { await exact(s)(1); s.end('D'); });
    const direct = directServer.address().port;
    const fullPort = await freePort(), rulesPort = await freePort();
    console.log(JSON.stringify({cert,key,peer:peerServer.address().port,direct,FULL:fullPort,RULES:rulesPort}));
    let text = '';
    for await (const chunk of process.stdin) text += chunk;
    const configs = text.trim().split('\n').map(JSON.parse);
    assert.equal(configs.length,26);
    for (const [n, cfg] of configs.slice(4).entries()) {
        const loaded = execFileSync(binary,['run','-test','-config','stdin:'],{
            input:JSON.stringify(cfg),env:{...process.env,XRAY_LOCATION_ASSET:geo},encoding:'utf8'
        });
        assert.match(loaded,/Configuration OK/,'Protocol fixture '+n);
    }

    function launch(config) {
        const process = spawn(binary,['run','-config','stdin:'],{
            stdio:['pipe','ignore','inherit'],
            env:{...globalThis.process.env,XRAY_LOCATION_ASSET:geo}
        });
        processes.add(process);
        process.stdin.end(JSON.stringify(config));
        return process;
    }
    async function stop(p) {
        if (p.exitCode === null && p.signalCode === null) {
            const done = once(p,'exit');
            p.kill();
            await done;
        }
        processes.delete(p);
    }
    async function openTls(port) {
        for (let i=0;i<120;i++) {
            const s = tls.connect({host:'127.0.0.1',port,ca:cert,servername:'localhost',minVersion:'TLSv1.2'});
            try { await once(s, 'secureConnect'); return s; }
            catch { s.destroy(); await delay(30); }
        }
        throw Error('core did not accept TLS on its assigned port');
    }
    async function marker(port, user, host, targetPort, badPassword = false) {
        const s = await openTls(port);
        s.setTimeout(2500, () => s.destroy(Error('SOCKS timeout')));
        const read = exact(s);
        try {
            s.write(Buffer.from([5,1,2]));
            assert.deepEqual([...await read(2)],[5,2]);
            const pass = badPassword ? 'bad' : 'secret-'+user;
            s.write(Buffer.concat([Buffer.from([1,user.length]),Buffer.from(user),Buffer.from([pass.length]),Buffer.from(pass)]));
            const reply = await read(2);
            if (badPassword) { assert.notEqual(reply[1],0); return 'denied'; }
            assert.equal(reply[1],0);
            const addr = net.isIPv4(host) ? Buffer.from([1,...host.split('.').map(Number)]) : Buffer.concat([Buffer.from([3,host.length]),Buffer.from(host)]);
            s.write(Buffer.concat([Buffer.from([5,1,0]),addr,Buffer.from([targetPort >> 8,targetPort & 255])]));
            const response = await read(4);
            if (response[1] !== 0) return 'blocked';
            await read(response[3] === 4 ? 18 : response[3] === 1 ? 6 : (await read(1))[0]+2);
            s.write('.');
            return (await read(1)).toString();
        } catch (e) {
            if (host === 'blocked.invalid' && (e.message === 'EOF' || e.code === 'ECONNRESET')) return 'blocked';
            throw e;
        } finally { s.destroy(); }
    }

    for (const [i, config] of configs.slice(0,4).entries()) {
        assert.equal(config.inbounds.length,1);
        assert.equal(config.inbounds[0].listen,'127.0.0.1');
        assert.equal(config.inbounds[0].settings.udp,false);
        assert.equal(config.inbounds[0].port,i%2===0 ? fullPort : rulesPort);
    }
    let full=launch(configs[0]), rules=launch(configs[1]);
    assert.equal(await marker(fullPort,'FULL','127.0.0.1',direct),'P');
    assert.equal(await marker(fullPort,'FULL','blocked.invalid',direct),'P');
    assert.equal(await marker(rulesPort,'RULES','127.0.0.1',direct),'D');
    assert.equal(await marker(rulesPort,'RULES','proxied.invalid',direct),'P');
    assert.equal(await marker(rulesPort,'RULES','blocked.invalid',direct),'blocked');
    assert.equal(await marker(rulesPort,'RULES','127.0.0.1',direct,true),'denied');
    assert.deepEqual(peerTargets.splice(0),['127.0.0.1','blocked.invalid','proxied.invalid']);
    await stop(full); await stop(rules);

    full=launch(configs[2]); rules=launch(configs[3]);
    assert.equal(await marker(fullPort,'FULL','127.0.0.1',direct),'P');
    assert.equal(await marker(rulesPort,'RULES','127.0.0.1',direct),'D');
    assert.equal(await marker(rulesPort,'RULES','mail.google.com',direct),'P');
    assert.equal(await marker(rulesPort,'RULES','unlisted-7a4b917e.net',direct),'P');
    assert.deepEqual(peerTargets,['127.0.0.1','mail.google.com','unlisted-7a4b917e.net']);
    await stop(full); await stop(rules);

    // This third, disposable core alone exposes RoutingService.TestRoute on loopback.
    // Exercise the actual rule matcher with UDP traffic context independently of SOCKS UDP policy.
    const fixture = configs[3], apiPort = await freePort();
    fixture.api = {tag:'fixture-api',listen:'127.0.0.1:'+apiPort,services:['RoutingService']};
    const verifier = launch(fixture);
    const readySocket = await openTls(rulesPort);
    readySocket.destroy();
    const session = http2.connect('http://127.0.0.1:'+apiPort);
    function field(no,bytes) { return Buffer.concat([Buffer.from([no*8+2,bytes.length]),bytes]); }
    async function route(network,domain,port) {
        const number = port < 128 ? [port] : [(port & 127) | 128,port >> 7];
        const context = Buffer.concat([Buffer.from([16,network,48,...number]),field(7,Buffer.from(domain))]);
        const query = Buffer.concat([field(1,context),field(2,Buffer.from('outbound'))]);
        const header=Buffer.alloc(5);
        header.writeUInt32BE(query.length,1);
        const req=session.request({':method':'POST',':path':'/xray.app.router.command.RoutingService/TestRoute','content-type':'application/grpc','te':'trailers'});
        req.end(Buffer.concat([header,query]));
        const parts=[];
        for await (const p of req) parts.push(p);
        const data=Buffer.concat(parts).subarray(5);
        assert.equal(data[0],98,'RoutingContext.OutboundTag');
        return data.subarray(2,2+data[1]).toString();
    }
    try {
        assert.equal(await route(3,'mail.google.com',443),'block');
        assert.equal(await route(2,'mail.google.com',443),'proxy');
        assert.equal(await route(2,'www.baidu.com',443),'direct');
    } finally { session.close(); await stop(verifier); }
} finally { cleanup(); }
