// Node 22+. Run from any directory after gradlew baselineClasspath.
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { rm } from 'node:fs/promises';
import { createServer } from 'node:net';
import { createServer as httpServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { once } from 'node:events';

const root = resolve(import.meta.dirname, '..');
assert(process.env.JAVA_HOME, 'Set JAVA_HOME to a JDK (avoid launcher shims on PATH)');
const java = join(process.env.JAVA_HOME, 'bin', 'java');
const samples = Number(process.argv[2] ?? 10);
const concurrency = Number(process.argv[3] ?? 1);
const mode = process.argv[4] ?? '--manual';
// Do not propagate payment credentials into Java, build tools or PostgreSQL.
const gateway = {};
for (const name of ['RAZORPAY_KEY_ID','RAZORPAY_KEY_SECRET','RAZORPAY_WEBHOOK_SECRET']) {
    if (process.argv[5]==='--razorpay' && process.env[name]) gateway[name]=process.env[name];
    delete process.env[name];
}
delete process.env.NEXA_CONTRACT_PORT;
if(process.argv[5]==='--razorpay') {
    assert(mode==='--nexa' && gateway.RAZORPAY_KEY_ID?.startsWith('rzp_test_') && gateway.RAZORPAY_KEY_SECRET,'Test credentials required');
}
const nexa = mode === '--nexa' || mode === '--nexa-test';
assert(nexa || ['--manual', '--worker', '--demo-worker', '--restart'].includes(mode));
const worker = nexa || mode === '--worker' || mode === '--demo-worker';
assert(!worker || (samples === 1 && concurrency === 1), 'Use 1 1 --worker for scheduled recovery');
assert(Number.isInteger(samples) && samples >= 1 && samples <= 500);
assert(Number.isInteger(concurrency) && concurrency >= 1 && concurrency <= 50);
const pg = process.env.PG_BIN ?? (process.platform === 'win32' ? 'C:/Program Files/PostgreSQL/16/bin' : '');
const dir = mkdtempSync(join(tmpdir(), 'taef-baseline-'));
const data = join(dir, 'db');
const cloud=mode==='--nexa' && ['--razorpay','--cloud-check'].includes(process.argv[5]);
const scoped=cloud || (mode==='--nexa-test' && process.argv[5]==='--fixture');
let store,server,serverPort;
let password = randomUUID();
const admin = randomUUID();
const children = [];
let running = false;
let interrupted = false;
process.on('SIGINT', () => { interrupted = true; });

async function port(requested = 0) {
    const server = createServer().listen(requested, '127.0.0.1');
    await once(server, 'listening');
    const value = server.address().port;
    server.close();
    await once(server, 'close');
    return value;
}

function postgres(tool, args) {
    execFileSync(join(pg, tool), args, { cwd: dir, windowsHide: true, stdio: 'inherit' });
}

async function launch(module, args) {
    console.log('Starting', module);
    const cp = readFileSync(join(root, 'taef-' + module, 'build/baseline/classpath.txt'), 'utf8');
    const main = module === 'server' ? 'TaefServerApplication' : 'TaefSimulatorApplication';
    const bind = module==='server' ? (serverPort ??= mode==='--nexa'?8080:await port()) : await port();
    const url = 'http://127.0.0.1:' + bind;
    const env = Object.fromEntries(Object.entries(process.env).filter(([key]) =>
        !/^(SPRING_|TAEF_|SERVER_|FLYWAY_)/i.test(key)));
    if(module==='server')env.SPRING_DATASOURCE_PASSWORD = password;
    env.TAEF_ADMIN_MASTER_KEY = admin;
    const child = spawn(java, ['-cp', cp, 'com.taef.' + module + '.' + main,
        '--server.address=127.0.0.1', '--server.port=' + bind, ...args],
        { cwd: dir, env, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
    if(module==='server')server=child;
    children.push(child);
    let output = '';
    let ready = false;
    for (const stream of [child.stdout, child.stderr]) {
        stream.on('data', chunk => {
            output = (output + chunk).slice(-6000);
            ready ||= output.includes('Started ' + main);
        });
    }
    child.on('error', error => { output += error.message; });
    child.diagnostics = () => output.replaceAll(password, '[hidden]').replaceAll(admin, '[hidden]');
    for (let i = 0; i < (cloud?960:240); i++) {
        if (interrupted || !child.pid || child.exitCode !== null) break;
        if (ready) {
            console.log(module, 'ready');
            return url;
        }
        await sleep(250);
    }
    throw Error(module + ' failed to start');
}

async function http(url, token, body, method = body ? 'POST' : 'GET', expected) {
    if (interrupted) throw Error('Interrupted');
    const headers = { 'Content-Type': 'application/json' };
    if (token) headers.Authorization = 'Bearer ' + token;
    const response = await fetch(url, {
        headers, method, body: JSON.stringify(body), redirect: 'error', signal: AbortSignal.timeout(30000)
    });
    const text = await response.text();
    if (expected ? response.status !== expected : !response.ok)
        throw Error(method + ' ' + url + ' HTTP ' + response.status + ' ' + text.slice(0, 300));
    return text && JSON.parse(text);
}

async function run() {
    if (mode === '--nexa') {
        for (const number of [3000,8080,8082]) {
            try { await port(number); }
            catch (cause) { throw new Error('Port '+number+' unavailable. Stop the existing instance before launching.', {cause}); }
        }
    }
    const dbPort = await port();
    if(!cloud){
    const pwFile = join(dir, 'pw');
    writeFileSync(pwFile, password, { mode: 0o600 });
    postgres('initdb', ['-D', data, '-U', 'baseline', '--auth=scram-sha-256', '--pwfile=' + pwFile,
        '--no-locale', '--encoding=UTF8', '--no-sync']);
    await rm(pwFile);
    postgres('pg_ctl', ['-D', data, '-o', '-h 127.0.0.1 -p ' + dbPort, '-l', join(dir, 'pg.log'), '-w', 'start']);
    running = true;
    }
    if(scoped){
        const {storage}=await import('./phase22.mjs');
        store=await storage(dir,cloud?null:{host:'127.0.0.1',user:'baseline',password,database:'postgres',port:dbPort});
        password=store.password;
        if(cloud)console.log('Verified Supabase session · taef22 and nexa22');
    }
    const sim = await launch('simulator', ['--taef.simulator.extra-ports=false']);
    const startServer = async enabled => await launch('server', [
        ...(store?.args??['--spring.datasource.url=jdbc:postgresql://127.0.0.1:'+dbPort+'/postgres','--spring.datasource.username=baseline']), '--spring.flyway.enabled=true',
        '--taef.recovery.worker.enabled=' + enabled, '--taef.demo.enabled=false',
        ...(mode === '--restart' ? ['--taef.recovery.worker.interval=250'] : []),
        ...(nexa ? ['--taef.ssrf.allow-loopback=true','--taef.resource.default-lease-ttl=20m'] : []),
        ...(mode === '--demo-worker' || nexa ? ['--taef.recovery.stuck-threshold=2s',
            '--taef.recovery.worker.interval=1000'] : []),
        ...['payment', 'inventory', 'order'].map(name => '--taef.simulator.' + name + '-url=' + sim)
    ]) + '/api/v1';
    const api = await startServer(worker);
    const register = existing => existing ? http(api+'/admin/apps/'+existing+'/keys/rotate',admin,{gracePeriodSeconds:0}) : http(api + '/admin/apps', admin,
        { name: nexa ? 'Nexa' : 'Baseline', ownerEmail: 'baseline@example.test' });
    const {rawApiKey:key,appId}=store?await store.identity(register):await register();
    assert(key);
    const restartServer=async()=>{
        await stop(server);
        children.splice(children.indexOf(server),1);
        assert.equal(await startServer(worker),api);
        if(store)assert.equal((await store.identity(register)).appId,appId);
        console.log('TAEF restarted using the same tenant. Sign in again if prompted.');
    };
    if (nexa) {
        const { runNexa } = await import('./nexa-local.mjs');
        return runNexa({ operator:admin,store,restartServer,serverDown:()=>server.exitCode!==null || !!server.signalCode,gateway, root, dir, pg, dbPort, password, api, key, appId, sim, port, http, children,
            test: mode === '--nexa-test', interrupted: () => interrupted });
    }
    function fixture(sql) {
        execFileSync(join(pg, 'psql'), ['-X', '-h', '127.0.0.1', '-p', String(dbPort), '-U', 'baseline',
            '-d', 'postgres', '-v', 'ON_ERROR_STOP=1', '-c', sql],
            { env: { ...process.env, PGPASSWORD: password }, windowsHide: true });
    }
    fixture("INSERT INTO resources SELECT 'test-' || i, 'GENERIC', 'AVAILABLE' FROM generate_series(1," +
        (samples + 8) + ") AS i");

    let sequence = 0;
    if (mode === '--restart') {
        return restartCheck(api, key, fixture, startServer);
    }
    async function scenario(kind) {
        const id = ++sequence;
        const decline = kind === 'decline' || kind === 'failed-payment';
        const conflict = kind === 'conflict';
        const start = performance.now();
        const tx = await http(api + '/transactions', key,
            { externalReferenceId: 'bench-' + id, resourceLocks: ['test-' + id] });
        assert.equal(tx.status, 'RUNNING');
        const tid = tx.transactionId;
        if (worker) console.log(tid, 'RUNNING');
        const path = api + '/transactions/' + tid;
        await http(sim + '/payment/charge', null, { transactionId: tid, amount: 100,
            customerEmail: 'test@example.test', faultMode: decline ? 'DECLINED' : 'TIMEOUT_AFTER_COMMIT'
        }, 'POST', decline ? 400 : 504);
        for (const name of ['inventory', 'order']) {
            const status = kind === 'missing-payment' && name === 'order' ? 'TIMEOUT' :
                kind === 'decline' || kind === 'paid-but-failed' ||
                (conflict && name === 'order') ? 'FAILED' : 'SUCCESS';
            await http(sim + '/' + name + '/' + tid + '/status?value=' + status, null, undefined, 'PUT');
        }
        const receipt = await http(path + '/ambiguous', key, { participantId: 'payment', failureReason: kind });
        assert.equal(receipt.recoveryScheduled, worker);
        assert.equal((await http(path, key)).status, 'IN_DOUBT');
        if (worker) console.log('Payment returned HTTP 504 after commit. IN_DOUBT. Waiting for worker...');
        const trigger = performance.now();
        if (worker) {
            let status;
            do {
                await sleep(250);
                status = await http(path, key);
                assert(performance.now() - trigger < 50000, 'Worker timed out: ' + JSON.stringify(status));
            } while (!['COMPLETED', 'COMPENSATED', 'MANUAL_ESCALATION'].includes(status.status));
            assert.equal(status.retryCount, 1);
        } else {
            await http(path + '/recovery/trigger', key, {});
        }
        const end = performance.now();
        const audit = await http(path + '/audit', key);
        const state = audit.transaction.status;
        assert.equal(audit.latestFusion.evidenceCount, 3);
        assert.equal(audit.latestDecision.confidence, audit.latestFusion.confidence);
        if (kind === 'missing-payment') {
            // First sweep has a successful payment but an unresolved order.
            assert.equal(state, 'IN_DOUBT');
            await http(sim + '/order/' + tid + '/status?value=SUCCESS', null, undefined, 'PUT');
            fixture("UPDATE participant_configs SET status_query_path='/absent/{transactionId}' WHERE participant_id='payment_gateway'");
            await http(path + '/recovery/trigger', key, {});
            const missing = await http(path + '/audit', key);
            assert.equal(missing.latestFusion.evidenceCount, 2);
            assert(missing.latestFusion.confidence > 0.85);
            assert.match(missing.latestDecision.reason, /Payment confirmation missing/);
            assert.equal(missing.transaction.status, 'IN_DOUBT');
            assert.equal(missing.reservations[0].status, 'RESERVED');
            fixture("UPDATE participant_configs SET status_query_path='/payment/{transactionId}/status' WHERE participant_id='payment_gateway'");
            await http(path + '/recovery/trigger', key, {});
            const recovered = await http(path + '/audit', key);
            assert.equal(recovered.transaction.status, 'COMPLETED');
            assert.equal(recovered.reservations[0].status, 'COMMITTED');
            await http(path + '/recovery/trigger', key, {}, 'POST', 409);
            return { kind, missing: missing.transaction.status, restored: recovered.transaction.status };
        }
        if (['failed-payment', 'paid-but-failed', 'weak-payment'].includes(kind)) {
            assert(audit.latestFusion.confidence >= 0.85);
            assert.equal(audit.latestDecision.decision, 'WAIT');
            assert.match(audit.latestDecision.reason, /Payment/);
            assert.equal(state, 'IN_DOUBT');
            assert.equal(audit.reservations[0].status, 'RESERVED');
            const legacy = new URL('/transactions/' + tid + '/transition', api);
            await http(legacy, null, { newState: 'VERIFIED_SUCCESS', reason: 'override' }, 'POST', 409);
            if (kind === 'weak-payment') {
                await http(sim + '/payment/' + tid + '/status?value=TIMEOUT', null, undefined, 'PUT');
                await http(path + '/recovery/trigger', key, {});
                const retry = await http(path + '/audit', key);
                assert.equal(retry.transaction.status, 'IN_DOUBT');
                assert.equal(retry.latestFusion.evidenceCount, 3);
                assert.match(retry.latestDecision.reason, /Payment confirmation missing or unknown/);
            }
            return { kind, state, confidence: audit.latestFusion.confidence, reason: audit.latestDecision.reason };
        }
        if (kind === 'weak-support') {
            const { confidence, scoresByState } = audit.latestFusion;
            assert.equal(scoresByState.SUCCESS, 1);
            assert(confidence > 0 && confidence <= 0.1);
            assert.equal(state, 'MANUAL_ESCALATION');
            assert.equal(audit.reservations[0].status, 'RESERVED');
            return { tid, kind, state, support: scoresByState.SUCCESS, confidence };
        }
        assert.equal(state, conflict ? 'IN_DOUBT' : decline ? 'COMPENSATED' : 'COMPLETED');
        assert.equal(audit.reservations[0].status, conflict ? 'RESERVED' : decline ? 'RELEASED' : 'COMMITTED');
        if (worker) console.log({ evidence: audit.latestFusion, state, reservation: audit.reservations[0].status });
        return { tid, kind, state, recoveryMs: end - trigger, flowMs: end - start };
    }

    if (!worker) {
        for (const kind of ['lost-response', 'decline', 'conflict']) console.log(await scenario(kind));
    }
    const rows = [];
    const start = performance.now();
    for (let i = 0; i < samples; i += concurrency) {
        const results = await Promise.allSettled(Array.from({length: Math.min(concurrency, samples - i)},
            () => scenario('lost-response')));
        for (const result of results) {
            if (result.status === 'rejected') throw result.reason;
            rows.push(result.value);
        }
    }
    const seconds = (performance.now() - start) / 1000;
    if (!worker) {
        // Only the payment report carries weight. Keep this fixture outside timed samples.
        fixture("UPDATE evidence_sources SET reliability_score = CASE WHEN source_id='PAYMENT' THEN 0.1 ELSE 0 END");
        console.log(await scenario('weak-support'));
        fixture("UPDATE evidence_sources SET reliability_score = CASE WHEN source_id='PAYMENT' THEN 0.1 ELSE 0.95 END");
        for (const kind of ['failed-payment', 'paid-but-failed', 'weak-payment']) {
            console.log(await scenario(kind));
        }
        // Only the isolated baseline tenant uses these local HTTP adapters.
        fixture(`INSERT INTO participant_configs(app_id,participant_id,base_url,status_query_path,initial_reliability)
            SELECT app_id, name_id, '${sim}', route, 0.95 FROM apps CROSS JOIN (VALUES
              ('payment_gateway','/payment/{transactionId}/status'),
              ('inventory_service','/inventory/{transactionId}/status'),
              ('order_service','/order/{transactionId}/status')
            ) AS roles(name_id,route) WHERE owner_email='baseline@example.test'`);
        console.log(await scenario('missing-payment'));
    }
    function summary(field) {
        const values = rows.map(row => row[field]).sort((a,b) => a-b);
        const p = q => +values[Math.ceil(q * values.length) - 1].toFixed(2);
        return { p50: p(.50), p95: p(.95), max: p(1) };
    }
    const report = { timestamp: new Date(), mode, samples, concurrency, flowsPerSecond: +(samples / seconds).toFixed(2),
        recoveryMs: summary('recoveryMs'), flowMs: summary('flowMs') };
    console.log(report);
    mkdirSync(join(root, 'build/baseline'), {recursive: true});
    writeFileSync(join(root, 'build/baseline/run-' + Date.now() + '.json'), JSON.stringify({report, rows}, null, 2));
}

async function stop(child) {
    if (child.pid && child.exitCode === null && !child.signalCode) {
        const closed = once(child, 'close');
        child.kill();
        await closed;
    }
}

async function restartCheck(api, key, fixture, startServer) {
    const calls = [];
    let restored = false;
    let failed = false;
    let uncertain = false;
    let reads = 0;
    const remote = httpServer(async (req, res) => {
        res.setHeader('content-type', 'application/json');
        if (req.method === 'GET') {
            reads++;
            return res.end(JSON.stringify({status: uncertain && reads % 3 === 0 ? 'FAILED' : failed ? 'FAILED' : 'SUCCESS'}));
        }
        let data = '';
        for await (const chunk of req) data += chunk;
        const command = JSON.parse(data);
        calls.push({...command, time: Date.now(), header: req.headers['idempotency-key']});
        if (command.participantId === 'payment' && (!restored || failed)) {
            res.statusCode = failed ? 503 : 202;
            return res.end('{}');
        }
        res.end(JSON.stringify({...command, status: failed ? 'CANCELLED' : 'CONFIRMED'}));
    });
    remote.listen(0, '127.0.0.1');
    await once(remote, 'listening');
    try {
        fixture(`INSERT INTO participant_configs(app_id,participant_id,base_url,status_query_path,
                     recovery_action_path,initial_reliability)
                 SELECT app_id,role_id,'http://127.0.0.1:${remote.address().port}',
                    '/status/{transactionId}', '/action/{transactionId}', 0.95
                 FROM apps CROSS JOIN (VALUES ('payment'),('inventory'),('order')) AS roles(role_id)
                 WHERE owner_email='baseline@example.test'`);
        async function begin(n) {
            const tx = await http(api + '/transactions', key, {
                externalReferenceId: 'restart-' + n, resourceLocks: ['test-' + n]
            });
            const path = '/transactions/' + tx.transactionId;
            await http(api + path + '/ambiguous', key, {});
            await http(api + path + '/recovery/trigger', key, {});
            return path;
        }
        async function waitFor(path, target) {
            for (let i = 0; i < 100; i++) {
                const audit = await http(api + path + '/audit', key);
                if (audit.transaction.status === target) return audit;
                await sleep(200);
            }
            throw Error('Timed out waiting for ' + target);
        }
        const path = await begin(1);
        const pending = await http(api + path + '/audit', key);
        assert.equal(pending.transaction.status, 'VERIFIED_SUCCESS');
        assert.equal(pending.recoveryActions.filter(a => a.acknowledgedAt).length, 2);
        assert.equal(pending.recoveryActions.find(a => a.participantId === 'payment').lastHttpStatus, 202);
        assert.equal(pending.reservations[0].status, 'RESERVED');
        assert.equal(calls.length, 3);
        await http(api + path + '/recovery/trigger', key, {});
        assert.equal(calls.length, 3);
        console.log('202 pending. Stopping the server before retry.');
        await stop(children.at(-1));
        restored = true;
        api = await startServer(true);
        const completed = await waitFor(path, 'COMPLETED');
        assert(completed.recoveryActions.every(a => a.acknowledgedAt));
        assert.equal(completed.recoveryActions.find(a => a.participantId === 'payment').attempts, 2);
        assert.equal(completed.reservations[0].status, 'COMMITTED');
        assert.equal(reads, 3);
        assert.equal(calls.length, 4);
        assert.equal(calls[3].participantId, 'payment');
        assert.equal(calls[3].header, calls.find(c => c.participantId === 'payment').header);
        assert(calls.every(c => c.header && c.header === c.idempotencyKey));
        console.log('Restart recovered only the unacknowledged payment with its original key.');

        failed = true;
        const second = await begin(2);
        const exhausted = await waitFor(second, 'MANUAL_ESCALATION');
        assert.equal(exhausted.recoveryActions.find(a => a.participantId === 'payment').attempts, 3);
        assert.equal(exhausted.reservations[0].status, 'RESERVED');
        const cancel = calls.filter(c => c.action === 'CANCEL' && c.participantId === 'payment');
        assert.equal(cancel.length, 3);
        assert.equal(new Set(cancel.map(c => c.header)).size, 1);
        const gaps = cancel.slice(1).map((c, i) => c.time - cancel[i].time);
        assert(gaps[0] >= 1950 && gaps[1] >= 3950);
        console.log('Persistent failure escalated. Retry delays in ms:', gaps);

        // Age only the initial attempt. The next attempt must respect 2s backoff,
        // even with the normal 30s stuck threshold.
        failed = false;
        uncertain = true;
        const tx = await http(api + '/transactions', key, {
            externalReferenceId: 'retry-check', resourceLocks: ['test-3']
        });
        const retryPath = '/transactions/' + tx.transactionId;
        await http(api + retryPath + '/ambiguous', key, {});
        fixture("UPDATE transactions SET updated_at=updated_at-interval '1 minute' WHERE order_id='retry-check'");
        const early = Date.now();
        for (let i = 0; i < 50; i++) {
            const audit = await http(api + retryPath + '/audit', key);
            if (audit.latestDecision?.decision === 'WAIT') break;
            await sleep(100);
        }
        uncertain = false;
        const retried = await waitFor(retryPath, 'COMPLETED');
        assert.equal(retried.transaction.retryCount, 2);
        assert(Date.now() - early < 15000);
        console.log('Evidence retry completed after', Date.now() - early, 'ms');
    } finally {
        remote.close();
        remote.closeAllConnections();
    }
}

try {
    await run();
} catch (error) {
    for (const child of children) console.error(child.diagnostics());
    throw error;
} finally {
    for (const child of children.reverse()) await stop(child);
    if(store)await store.db.end();
    if (running) postgres('pg_ctl', ['-D', data, '-m', 'fast', '-w', 'stop']);
    // Windows may retain handles briefly after pg_ctl reports shutdown.
    await rm(dir, {recursive: true, force: true, maxRetries: 10, retryDelay: 200});
}
