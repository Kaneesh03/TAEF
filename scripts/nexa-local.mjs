import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { writeFileSync,cpSync, mkdirSync, symlinkSync, existsSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import { setTimeout as sleep } from 'node:timers/promises';

export async function runNexa({ operator,store,restartServer,serverDown,gateway, root, dir, pg, dbPort, password, api, key, appId, sim, port, http, children, test, interrupted }) {
    const nexa = resolve(process.env.NEXA_DIR || join(root, '..', 'nexa'));
    assert(existsSync(join(nexa, 'src/lib/taefCheckout.ts')), 'Set NEXA_DIR to the integrated Nexa directory');
    const cwd = join(dir, 'nexa');
    mkdirSync(cwd);
    // Never read or overwrite Nexa's .env, drizzle.config.json or existing .next build.
    for (const item of ['src', 'package.json', 'tsconfig.json', 'next.config.ts', 'postcss.config.mjs',
        'scripts/taef-sync.ts', 'public']) {
        if (existsSync(join(nexa, item))) cpSync(join(nexa, item), join(cwd, item), {recursive: true});
    }
    symlinkSync(join(nexa, 'node_modules'), join(cwd, 'node_modules'), 'junction');
    const dashboard = join(root, 'taef-dashboard');
    const live = join(dir,'dashboard');
    const dashboardPort = test ? await port() : 8082;
    const monitor = 'http://127.0.0.1:'+dashboardPort;
    execFileSync(process.execPath, ['node_modules/vite/bin/vite.js','build',
        '--outDir',live], {cwd:dashboard, windowsHide:true, stdio:'inherit'});
    const bind = test ? await port() : 3000;
    const shop = 'http://127.0.0.1:' + bind;
    const lab = randomUUID();
    const fixture = test && process.argv[5]==='--fixture';
    if (fixture) {
        const {startFixture}=await import('./razorpay-fixture.mjs');
        Object.assign(gateway,await startFixture());
    }
    const check=process.argv[5]==='--cloud-check';
    const razor = check || Boolean(gateway.RAZORPAY_KEY_ID);
    const mode=razor?'razorpay':'simulator';
    const env = { ...process.env, NEXA_GATEWAY:mode,NEXT_PUBLIC_NEXA_GATEWAY:mode, NEXT_TELEMETRY_DISABLED: '1', SESSION_SECRET: randomUUID(),
        TRANSACTION_RECOVERY_PROVIDER: 'taef', TAEF_API_KEY: key, TAEF_BASE_URL: new URL(api).origin,
        TAEF_PARTICIPANT_BASE_URL: sim, TAEF_REQUEST_TIMEOUT_MS: '15000', TAEF_LAB_KEY: lab, TAEF_REVIEW_SECRET:randomUUID(), ALLOW_DEMO_FAULT_INJECTION: 'false',
        NEXA_DB_SCHEMA:store?'nexa22':'', NEXA_DB_CA:store?.ca??'',
        DATABASE_URL: store?.url ?? 'postgresql://baseline:' + password + '@127.0.0.1:' + dbPort + '/nexa',
        ALLOWED_ORIGIN: shop };
    if(!store)execFileSync(join(pg, 'createdb'), ['-h','127.0.0.1','-p',String(dbPort),'-U','baseline','nexa'],
        {env: {...env, PGPASSWORD: password}, windowsHide:true});
    const node = (...args) => execFileSync(process.execPath, args, {cwd, env, windowsHide:true, stdio:'inherit'});
    const seeded=store && (await store.db.query('SELECT seeded FROM nexa22.launcher WHERE id=1')).rows[0].seeded;
    if(!seeded){
    node('--import', 'tsx', '-e', `
        const {generateMigration,generateDrizzleJson} = require('drizzle-kit/api');
        const schema = require('./src/db/schema.ts');
        const {pool} = require('./src/db/index.ts');
        (async () => {
            const client=await pool.connect();
            try{
            await client.query('BEGIN');
            if(process.env.NEXA_DB_SCHEMA && (await client.query("SELECT to_regclass('nexa22.nexa_lab') AS existing")).rows[0].existing)return;
            const sql = await generateMigration(generateDrizzleJson({}),generateDrizzleJson(schema));
            for (const statement of sql) await client.query(process.env.NEXA_DB_SCHEMA?statement.replaceAll('"public".','"nexa22".'):statement);
            await client.query("CREATE TABLE nexa_lab(scope uuid PRIMARY KEY,scenario text NOT NULL,expires_at timestamptz NOT NULL)");
            await client.query('COMMIT');
            }finally{client.release(true)}
        })().finally(()=>pool.end());
    `);
    node('--import', 'tsx', 'src/db/seed.ts');
    if(store)await store.db.query('UPDATE nexa22.launcher SET seeded=true WHERE id=1');
    }
    // A previous demonstration must never arm a new launcher session.
    if(store && !check)await store.db.query('DELETE FROM nexa22.nexa_lab');
    for (const name of ['payment','inventory','order']) {
        const payment = name === 'payment';
        await http(api + '/participants', key, {participantId:name, baseUrl:payment && !razor ? sim : shop,
            statusQueryPath: payment ? (razor?'/api/razorpay/evidence/{transactionId}':'/payment/{transactionId}/status') : '/api/participants/' + name + '/{transactionId}',
            recoveryActionPath: payment ? (razor?'/api/razorpay/evidence/{transactionId}':'/payment/{transactionId}/action') : null,
            supportedActions:'CONFIRM,CANCEL', initialReliability:payment ? 0.95 : 0.90, timeoutMs:payment && razor?11000:5000});
    }
    const cli = 'node_modules/next/dist/bin/next';
    console.log('Building isolated Nexa storefront');
    node(cli, 'build', '--webpack');
    function start(args, secrets={}) {
        const child = spawn(process.execPath, args, {cwd, env:{...env,...secrets}, windowsHide:true, stdio:['ignore','pipe','pipe']});
        let log = '';
        for (const stream of [child.stdout,child.stderr]) stream.on('data', chunk => log = (log+chunk).slice(-2400));
        child.diagnostics = () => Object.values(secrets).reduce((s,v)=>s.replaceAll(v,'[hidden]'),log).replaceAll(key,'[hidden]').replaceAll(password,'[hidden]').replaceAll(encodeURIComponent(password),'[hidden]');
        children.push(child);
        return child;
    }
    assert(appId);
    const ui = start([join(dashboard,'nexa-preview.mjs'),live,String(dashboardPort),api,shop,appId]);
    const web = start([cli,'start','-H','127.0.0.1','-p',String(bind)],gateway);
    const startSync = () => start(['--import','tsx','scripts/taef-sync.ts'],gateway);
    let sync = check ? null : startSync();
    const pauseSync = async () => {
        const exited = new Promise(resolve=>sync.once('exit',resolve));
        assert(sync.kill());
        await exited;
        return () => { sync = startSync(); };
    };
    for (let i=0; i<100; i++) {
        if (web.exitCode !== null || ui.exitCode !== null || interrupted()) break;
        try { if ((await fetch(shop+'/api/health')).ok && (await fetch(monitor)).ok) break; } catch {}
        await sleep(250);
    }
    const health = await http(shop+'/api/health');
    assert.equal(health.ok,true);
    assert.equal((await fetch(shop+'/live/index.html')).status,404);
    assert.equal((await fetch(shop+'/api/live')).status,404);
    assert.equal((await fetch(monitor)).status,200);
    await http(monitor+'/api/live',null,undefined,'GET',403);
    if(check){
        const {token}=await http(monitor+'/api/v1/dashboard/auth/login',null,{credential:key});
        assert.equal((await http(monitor+'/api/live',token)).appId,appId);
        assert((await http(shop+'/api/products?pageSize=40')).products.length);
        const auth=await http(monitor+'/api/v1/dashboard/auth/login',null,{credential:operator});
        await http(monitor+'/api/live/review',token,undefined,'GET',403);
        const review=await http(monitor+'/api/live/review',auth.token);
        assert(Array.isArray(review.queue) && Array.isArray(review.history));
        console.log('Persistent tenant, dashboard, operator queue and catalogue verified',appId);
        return;
    }
    if(store)writeFileSync(join(dir,'shop.ready'),'ready');
    if (test || (!store && process.env.TAEF_CHECK_DEMO === '1')) {
        console.log('Checking',shop,api,monitor);
        return verifyNexa({shop,api,key,http,lab,monitor,appId,fixture,pauseSync,restartServer,operator});
    }
    console.log('Payment mode:',mode);
    if(store) console.log('TAEF operator credential (private, this launch only)',operator);
    console.log('TAEF dashboard',monitor,'\nNexa tenant credential (keep private)',key);
    console.log('Nexa storefront',shop,store?'\nCtrl+C stops services. Supabase history is retained.':'\nCtrl+C stops the disposable demo.');
    while (!interrupted()) {
        if(store && serverDown())await restartServer();
        if(store && (sync.exitCode!==null || sync.signalCode)){
            children.splice(children.indexOf(sync),1);
            sync=startSync();
        }
        if (children.some(c => c.exitCode !== null)) throw Error('A local service stopped');
        await sleep(500);
    }
}

async function verifyNexa({shop,api,key,http,lab,monitor,appId,fixture,pauseSync,restartServer,operator}) {
    const dashboard = monitor+'/api/v1/dashboard';
    let {token} = await http(dashboard+'/auth/login',null,{credential:key});
    assert(token);
    assert((await http(dashboard+'/apps',token)).some(app=>app.appId===appId));
    const tenant = dashboard+'/tenants/'+appId;
    for (const path of ['/demo','/monitor','/dashboard','/api/demo/status','/api/taef/overview'])
        assert.equal((await fetch(shop+path)).status,404);
    await http(monitor+'/api/live',null,{scenario:'declined'},'POST',403);
    let cookie = '';
    const checkout = async payload => {
        const res = await fetch(shop+'/api/checkout',{method:'POST',headers:{cookie,'Content-Type':'application/json'},body:JSON.stringify(payload)});
        assert(res.ok,'Checkout HTTP '+res.status);
        return res.json();
    };
    const catalogue = async () => (await http(shop+'/api/products?pageSize=40')).products;
    const product = (await catalogue()).find(p=>p.stock >= (fixture?10:6));
    assert(product, 'Expected a seeded product with stock');
    let stock = product.stock;
    const reviews=[];
    let prior;
    let ordersChecked=0;
    const feed=async()=> (await fetch(monitor+'/api/live',{headers:{cookie,Authorization:'Bearer '+token}})).json();
    const control=async(body,status=200)=>{
        const response=await fetch(monitor+'/api/live',{method:'POST',headers:{cookie,Authorization:'Bearer '+token,'Content-Type':'application/json'},body:JSON.stringify(body)});
        assert.equal(response.status,status);
        if(response.ok)cookie=response.headers.get('set-cookie').split(';')[0];
    };
    assert.equal((await feed()).enabled,false);
    await control({scenario:'timeout_after_commit'},409);
    await control({enabled:true,scenario:'declined'},400);
    for (const example of fixture && process.env.TAEF_REVIEW_ONLY==='1'?['abandoned','conflicting_evidence','manual_review']:fixture?['live_success','success','timeout_after_commit','declined','abandoned','participant_unavailable','delayed_confirmation','conflicting_evidence','manual_review','duplicate_notification','webhook','late_capture','live_declined','lost_callback']:['success','declined','timeout_after_commit','participant_unavailable','manual_review']) {
        const live=['live_success','webhook','late_capture','live_declined','lost_callback'].includes(example);
        const scenario=live?'success':example;
        ordersChecked++;
        const payload = {customerName:'Demo Shopper',customerEmail:'demo@example.test',idempotencyKey:randomUUID(),
            shippingAddress:{line1:'1 Demo Street',city:'Chennai',state:'TN',postalCode:'600001',country:'IN'},
            paymentMethod:'upi',paymentDetails:{upiProvider:'Simulator'},items:[{productId:product.id,quantity:1}],
        };
        if(example==='webhook'){
            await control({scenario:'manual_review'});
            const stale=cookie;
            await control({enabled:false});
            cookie=stale;
            await control({scenario:'declined'},409);
        }
        if(!live){
            if(!(await feed()).enabled)await control({enabled:true});
            await control({scenario});
        }
        assert.equal((await feed()).enabled,!live);
        assert.equal((await feed()).scenario,live?null:scenario);
        // Existing simulator names are explicitly rejected. Dashboard-only names fail schema validation.
        if (!fixture || example==='success' || example==='timeout_after_commit' || example==='abandoned')
            await http(shop+'/api/checkout',null,{...payload,demoScenario:scenario},'POST',example==='abandoned'?422:400);
        if (prior && (!fixture || ordersChecked===2)) {
            assert((await checkout(prior)).replayed);
            assert.equal((await feed()).scenario,scenario);
        }
        prior = payload;
        const order = await checkout(payload);
        assert.equal((await feed()).scenario,null);
        if (fixture) {
            const {verifyGateway}=await import('./razorpay-fixture.mjs');
            const resume = example==='timeout_after_commit' ? await pauseSync() : null;
            await verifyGateway(shop,order,example.replace(/^live_/,''),example==='webhook');
            if (resume) {
                await restartServer();
                ({token}=await http(dashboard+'/auth/login',null,{credential:key}));
                resume();
                console.log('Restarted Nexa worker after simulated lost notification');
            }
        }
        console.log(live?'LIVE':'LAB',example,order.orderNumber,order.status);
        const replay = await checkout(payload);
        assert(replay.replayed && replay.orderNumber === order.orderNumber && !replay.gateway);
        const url = shop+'/api/transactions/'+order.orderNumber;
        await http(url,null,undefined,'GET',404);
        await http(url,lab,undefined,'GET',403);
        const expected = (['success','live_success','lost_callback','timeout_after_commit','webhook','late_capture'].includes(example) ||
            fixture && ['participant_unavailable','delayed_confirmation','duplicate_notification'].includes(example)) ? 'COMPLETED'
            : ['declined','live_declined'].includes(example) ? 'FAILED' : 'MANUAL_REVIEW';
        // Hosted checkout begins before the gateway callback. Its initial response
        // remains PROCESSING even after the server receives the signed webhook.
        if (scenario === 'timeout_after_commit') {
            if(fixture) {
                const pending=await http(shop+'/api/orders/'+order.orderNumber+'?token='+order.accessToken);
                assert.equal(pending.order.status,'PROCESSING');
            } else assert.equal(order.status,'RECOVERY_PENDING');
        }
        let snapshot;
        for (let i=0;i<130;i++) {
            snapshot = await http(url+'?token='+order.accessToken,lab);
            if (snapshot.order.status === expected) break;
            await sleep(500);
        }
        assert.equal(snapshot.order.status,expected);
        assert.equal(snapshot.paymentAttempts.length,1);
        assert.equal(snapshot.paymentLedger.reduce((n,item)=>n+item.chargeEffectCount,0),expected==='COMPLETED'?1:0);
        assert.equal(snapshot.inventoryReservations[0].status,expected==='COMPLETED'?'COMMITTED':expected==='FAILED'?'RELEASED':'RESERVED');
        if (expected !== 'FAILED') stock--;
        assert.equal((await catalogue()).find(p=>p.id===product.id).stock,stock);
        const audit = await http(api+'/transactions/'+snapshot.transaction.taefTransactionId+'/audit',key);
        const view = await http(monitor+'/api/live',token);
        view.audit = await http(tenant+'/transactions/'+snapshot.transaction.taefTransactionId+'/audit',token);
        const list = await http(tenant+'/transactions',token);
        assert(list.transactions.some(item=>item.orderId===order.orderNumber));
        assert.equal((await http(tenant+'/overview',token)).totalTransactions,ordersChecked);
        assert.equal((await http(dashboard+'/apps',token)).find(app=>app.appId===appId).totalTransactions,ordersChecked);
        const receipt = await http(shop+'/api/orders/'+order.orderNumber+'?token='+order.accessToken);
        assert.equal(receipt.order.status,expected);
        assert.equal(receipt.order.protectedPayment,true);
        assert.equal(receipt.order.paymentStarted,true);
        assert.equal(receipt.order.providerApproved,expected==='COMPLETED');
        assert.equal(receipt.order.localTransactionId,undefined);
        assert.equal(view.orders[0].scenario,scenario);
        assert.equal(view.orders[0].exercise,!live);
        if(live){
            assert(view.audit.latestFusion.evidenceCount>=3);
            assert(Number.isFinite(view.audit.latestDecision.appliedThreshold));
            assert(view.audit.timeline.every(entry=>Number.isFinite(Date.parse(entry.timestamp))));
        }
        assert.equal(view.orders[0].number,order.orderNumber);
        assert.equal(view.orders[0].attempts,1);
        assert.equal(view.orders[0].replays,1);
        assert.equal(receipt.order.delayed,['timeout_after_commit','participant_unavailable','manual_review','abandoned','delayed_confirmation','conflicting_evidence','late_capture','lost_callback'].includes(example));
        if(fixture){
            assert.equal(view.orders[0].notifications,example==='duplicate_notification'?1:0);
            if(example==='participant_unavailable')assert(view.orders[0].reads>=2);
            if(example==='delayed_confirmation')assert(view.orders[0].reads>=3);
            if(example==='conflicting_evidence')assert(JSON.stringify(view.audit.timeline).includes('FAILED'));
        }
        if(example==='abandoned') assert.equal(audit.transaction.retryCount,3);
        assert.equal(view.orders[0].charges,expected==='COMPLETED'?1:expected==='FAILED'?0:null);
        assert.equal(view.orders[0].stock,snapshot.inventoryReservations[0].status);
        assert.equal(view.audit.transaction.status,audit.transaction.status);
        if(scenario==='timeout_after_commit'||example==='lost_callback') assert(view.audit.timeline.some(e=>e.details?.toState==='IN_DOUBT' && e.details?.reason==='RESPONSE_LOST'));
        assert(view.audit.timeline.some(e=>e.details?.sourceId));
        console.log('Dashboard',view.audit.latestDecision?.decision,view.audit.latestFusion?.confidence);
        assert.equal(audit.transaction.status,expected==='COMPLETED'?'COMPLETED':expected==='FAILED'?'COMPENSATED':'MANUAL_ESCALATION');
        if (expected!=='MANUAL_REVIEW') assert(audit.recoveryActions[0].acknowledgedAt);
        console.log('Verified Nexa',expected,'TAEF',audit.transaction.status,'stock',stock);
        if(fixture && expected==='MANUAL_REVIEW')reviews.push({order,id:snapshot.transaction.taefTransactionId,example});
    }
    if(fixture){
        const endpoint=monitor+'/api/live/review';
        const auth=await http(dashboard+'/auth/login',null,{credential:operator});
        const queue=()=>http(endpoint,auth.token);
        await http(endpoint,token,undefined,'GET',403);
        await http(endpoint,token,{},'POST',403);
        assert.equal((await queue()).queue.length,3);
        for(const {id,example,order} of reviews){
            const payload=action=>({action,id,requestId:randomUUID(),remarks:'Fixture '+example});
            const send=body=>http(endpoint,auth.token,body);
            const decline=example==='abandoned';
            assert.equal((await send(payload('HOLD'))).result,'HELD');
            assert.equal((await send(payload('VERIFY'))).evidence,decline?'UNKNOWN':'CAPTURED');
            assert.equal((await send(payload(decline?'APPROVE':'REJECT'))).result,'BLOCKED');
            if(decline){
                const {recordLateDecline}=await import('./razorpay-fixture.mjs');
                recordLateDecline(order.orderNumber);
                assert.equal((await send(payload('APPROVE'))).result,'BLOCKED');
            }
            const request=payload(decline?'REJECT':example==='manual_review'?'APPROVE':'RETRY');
            await http(endpoint,auth.token,{...request,remarks:' '},'POST',400);
            const result=await send(request);
            console.log('Operator',example,result);
            assert.equal(result.result,'QUEUED');
            assert.equal((await send(request)).replayed,true);
            await http(endpoint,auth.token,payload('RETRY'),'POST',409);
            const expected=decline?'FAILED':'COMPLETED';
            let receipt;
            for(let i=0;i<75;i++){
                receipt=(await http(shop+'/api/orders/'+order.orderNumber+'?token='+order.accessToken)).order;
                if(receipt.status===expected)break;
                if(i===8 || i===20){
                    const status=await http(api+'/transactions/'+id+'/audit',key);
                    console.log('Review progress',example,receipt.status,status.transaction.status,status.transaction.retryCount,status.latestDecision?.decision);
                }
                await sleep(500);
            }
            console.log('Customer receipt after review',receipt.status);
            assert.equal(receipt.status,expected);
            const row=(await http(monitor+'/api/live',token)).orders.find(o=>o.id===id);
            assert.equal(row.charges,decline?0:1);
            assert.equal(row.stock,decline?'RELEASED':'COMMITTED');
            assert((await queue()).history.some(a=>a.request_id===request.requestId && a.remarks===request.remarks));
        }
        assert.equal((await queue()).queue.length,0);
        console.log('Operator access, review history, retry, approval, rejection and replay checks passed');
        const stats=await http(monitor+'/api/live/analytics',token);
        assert.equal(stats.rows.length,ordersChecked);
        assert(stats.rows.some(r=>r.conflict));
        assert(stats.rows.some(r=>!r.uncertain && r.state==='COMPLETED'));
        assert(stats.rows.some(r=>r.uncertain && !r.escalated && r.seconds>=0));
        assert(stats.rows.some(r=>r.lab));
        assert(stats.rows.some(r=>r.duplicates>0));
        console.log('Analytics verified',stats.rows.length,'orders',stats.trust.length,'sources');
        const latest=stats.rows[0].id;
        const audit=await http(tenant+'/transactions/'+latest+'/audit',token);
        assert(audit.timeline.some(e=>e.details?.inCurrentBatch && e.details.asOf && e.details.decayRate>=0));
        if(process.env.TAEF_VISUAL_CHECK==='1'){
          const responses={};
          for(const path of ['/api/live','/api/live/analytics','/api/v1/dashboard/apps','/api/v1/dashboard/auth/me',
            ...['overview','transactions','participants','transactions/'+latest+'/audit'].map(p=>'/api/v1/dashboard/tenants/'+appId+'/'+p)]){
              responses[path]=await http(monitor+path,token);
          }
          writeFileSync(join(process.cwd(),'build','phase24-fixture.json'),JSON.stringify(responses));
        }
    }
}
