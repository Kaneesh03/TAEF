// Local-only adapter for the original TAEF dashboard. No dashboard code is served by Nexa.
import {readFileSync} from 'node:fs';
import {review} from './review.mjs';
import {preview} from "vite";
import {createRequire} from "node:module";
import {randomUUID} from "node:crypto";
import {join} from "node:path";

const [outDir,port,api,shop,appId] = process.argv.slice(2);
const {Pool} = createRequire(join(process.cwd(),"package.json"))("pg");
const pool = new Pool({connectionString:process.env.DATABASE_URL,max:2,
  ssl:process.env.NEXA_DB_CA?{ca:readFileSync(process.env.NEXA_DB_CA)}:false,
  onConnect:async client=>{if(process.env.NEXA_DB_SCHEMA==='nexa22')await client.query('SET search_path TO nexa22')}
});
const razor=process.env.NEXA_GATEWAY==="razorpay";
const allowed = razor?["success","timeout_after_commit","declined","abandoned","participant_unavailable","delayed_confirmation","conflicting_evidence","manual_review","duplicate_notification"]:["success","declined","timeout_after_commit","manual_review","participant_unavailable"];

async function lab(req,res) {
  res.setHeader("Content-Type","application/json");
  res.setHeader("Cache-Control","no-store");
  function fail(code){res.statusCode=code;res.end("{}");}
  try {
    const authorization=req.headers.authorization;
    if(!authorization) return fail(403);
    const auth=await fetch(api+"/dashboard/auth/me",{headers:{authorization},signal:AbortSignal.timeout(4000)});
    if(!auth.ok) return fail(403);
    const me=await auth.json();
    if(!me.authenticated || !me.authorizedAppIds.some(id=>id===appId || id==="*")) return fail(403);
    if(req.url==='/analytics' && req.method==='GET'){
      if(!razor || process.env.NEXA_DB_SCHEMA!=='nexa22')return fail(404);
      const {rows}=await pool.query(`
        WITH recent AS (
          SELECT transaction_id,order_id,current_state,created_at,updated_at FROM taef22.transactions
          WHERE app_id=$1 ORDER BY created_at DESC LIMIT 100
        ), events AS (
          SELECT e.transaction_id, min(occurred_at) FILTER(WHERE to_state='IN_DOUBT') AS uncertain,
            bool_or(to_state='MANUAL_ESCALATION') AS escalated,
            max(occurred_at) FILTER(WHERE to_state IN ('COMPLETED','COMPENSATED')) AS resolved
          FROM taef22.transaction_events e JOIN recent USING(transaction_id) GROUP BY e.transaction_id
        ), sources AS (
          SELECT e.transaction_id,e.evidence_batch,bool_or(e.reported_state='FAILED') AND bool_or(e.reported_state='SUCCESS') AS conflict
          FROM taef22.evidence e JOIN recent USING(transaction_id) GROUP BY e.transaction_id,e.evidence_batch
        ), logs AS (
          SELECT m.taef_transaction_id, count(*) FILTER(WHERE a.event_type IN ('CHECKOUT_REPLAY','NOTIFICATION_REPLAY'))::int AS duplicates,
            bool_or(a.event_type IN ('RAZORPAY_TIMEOUT','RAZORPAY_UNKNOWN','PAYMENT_TIMEOUT','PAYMENT_UNKNOWN')) AS needed,
            bool_or(a.event_type='LAB_EXERCISE') AS lab
          FROM nexa22.transactions m JOIN recent r ON m.taef_transaction_id=r.transaction_id::text
          JOIN nexa22.audit_events a ON m.order_id=a.order_id GROUP BY m.taef_transaction_id
        )
        SELECT r.transaction_id id,r.order_id AS number,r.current_state state,
          extract(epoch from r.created_at)*1000 AS created, coalesce(l.needed,false) AS uncertain,
          e.escalated,extract(epoch from e.resolved-e.uncertain)::float AS seconds,
          EXISTS(SELECT 1 FROM sources s WHERE s.transaction_id=r.transaction_id AND s.conflict) AS conflict,
          coalesce(l.duplicates,0) duplicates,coalesce(l.lab,false) lab
        FROM recent r LEFT JOIN events e USING(transaction_id) LEFT JOIN logs l ON l.taef_transaction_id=r.transaction_id::text
        ORDER BY r.created_at DESC`,[appId]);
      const trust=await pool.query(`SELECT s.source_id,s.reliability_score,s.last_updated AT TIME ZONE 'UTC' AS last_updated,obs.reported_state,obs.captured_at AT TIME ZONE 'UTC' AS captured_at
        FROM taef22.evidence_sources s LEFT JOIN LATERAL (
          SELECT reported_state,captured_at FROM taef22.evidence WHERE source_id=s.source_id
          ORDER BY captured_at DESC LIMIT 1
        ) obs ON true WHERE starts_with(s.source_id,$1)`,[appId+':']);
      return res.end(JSON.stringify({appId,rows,trust:trust.rows}));
    }
    if(req.url==='/review'){
      if(!razor || process.env.NEXA_DB_SCHEMA!=='nexa22')return fail(404);
      return await review(req,res,{pool,shop,appId,me});
    }
    const scope=req.headers.cookie?.match(/(?:^|;\s*)nexa_lab=([a-f0-9-]{36})(?:;|$)/)?.[1];
    if(req.method==="POST"){
      let raw="";
      for await(const chunk of req){raw+=chunk;if(raw.length>256)return fail(400);}
      let body;
      try{body=JSON.parse(raw)}catch{return fail(400)}
      const {scenario,enabled}=body??{};
      const id=scope??randomUUID();
      if(typeof enabled==='boolean' && scenario===undefined){
        if(!enabled){
          if(scope)await pool.query('DELETE FROM nexa_lab WHERE scope=$1',[scope]);
          res.setHeader('Set-Cookie','nexa_lab=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0');
          return res.end(JSON.stringify({enabled:false,scenario:null}));
        }
        await pool.query(`INSERT INTO nexa_lab VALUES ($1,'idle',now()+interval '10 minutes')
          ON CONFLICT(scope) DO UPDATE SET scenario='idle',expires_at=excluded.expires_at`,[id]);
      } else {
        if(enabled!==undefined || !allowed.includes(scenario))return fail(400);
        if(!scope)return fail(409);
        const result=await pool.query(`UPDATE nexa_lab SET scenario=$2,expires_at=now()+interval '10 minutes'
          WHERE scope=$1 AND expires_at>clock_timestamp()`,[scope,scenario]);
        if(!result.rowCount)return fail(409);
      }
      res.setHeader("Set-Cookie","nexa_lab="+id+"; HttpOnly; SameSite=Strict; Path=/; Max-Age=660");
      return res.end(JSON.stringify({enabled:true,scenario:scenario??null}));
    }
    if(req.method!=="GET") return fail(405);
    const {rows}=await pool.query(`
      SELECT o.order_number AS number, o.status, o.total_cents AS amount, o.currency,
        EXISTS(SELECT 1 FROM audit_events WHERE order_id=o.id AND event_type='LAB_EXERCISE') AS exercise,
        (SELECT status FROM payment_attempts WHERE order_id=o.id LIMIT 1) AS observation,
        (SELECT scenario FROM payment_attempts WHERE order_id=o.id LIMIT 1) AS scenario,
        (SELECT raw_response->>'paymentMethod' FROM payment_attempts WHERE order_id=o.id LIMIT 1) AS method,
        extract(epoch from o.updated_at-o.created_at)::float AS duration,
        t.taef_transaction_id AS id,
        (SELECT count(*)::int FROM audit_events WHERE order_id=o.id AND event_type='CHECKOUT_REPLAY') AS replays,
        (SELECT count(*)::int FROM audit_events WHERE order_id=o.id AND event_type='NOTIFICATION_REPLAY') AS notifications,
        (SELECT coalesce((raw_response->>'evidenceReads')::int,0) FROM payment_attempts WHERE order_id=o.id LIMIT 1) AS reads,
        (SELECT count(*)::int FROM payment_attempts WHERE order_id=o.id) AS attempts,
        (SELECT sum(charge_effect_count)::int FROM payment_ledger WHERE order_id=o.id) AS charges,
        (SELECT string_agg(DISTINCT status, ', ') FROM inventory_reservations WHERE order_id=o.id) AS stock
      FROM orders o JOIN transactions t ON t.order_id=o.id
      WHERE t.taef_transaction_id IS NOT NULL
      ORDER BY o.created_at DESC LIMIT 50`);
    const armed=await pool.query("SELECT scenario,expires_at FROM nexa_lab WHERE scope=$1 AND expires_at>now()",[scope]);
    const url=new URL(shop);
    if(req.headers.host==="localhost:"+port) url.hostname="localhost";
    res.end(JSON.stringify({appId,razor,shop:url.origin,orders:rows,enabled:!!armed.rowCount,expires:armed.rows[0]?.expires_at,
      scenario:armed.rows[0]?.scenario==='idle'?null:armed.rows[0]?.scenario??null}));
  } catch {fail(503);}
}
await preview({configFile:false,root:outDir,build:{outDir},preview:{
  host:"127.0.0.1",port:Number(port),strictPort:true,cors:false,
  proxy:{"/api/v1/dashboard":{target:new URL(api).origin,changeOrigin:true,
    configure(proxy){proxy.on("proxyReq",out=>{out.removeHeader("origin");out.removeHeader("cookie")});}}}
},plugins:[{name:"local-nexa",configurePreviewServer(server){
  server.middlewares.use("/api/live",lab);
}}]});
