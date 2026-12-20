import {createRequire} from 'node:module';
import {readFileSync,cpSync,writeFileSync} from 'node:fs';
import {join,resolve} from 'node:path';
import {execFileSync} from 'node:child_process';
import assert from 'node:assert/strict';

const root=resolve(import.meta.dirname,'..');
const {Client}=createRequire(join(resolve(process.env.NEXA_DIR || join(root,'../nexa')),'package.json'))('pg');
const ca=join(root,'scripts/supabase-ca.crt');
function cloudConfig(){
  const config=Object.fromEntries(readFileSync(join(root,'.env'),'utf8').split(/\r?\n/)
    .filter(s=>s.includes('=')).map(s=>[s.slice(0,s.indexOf('=')),s.slice(s.indexOf('=')+1)]));
  const ref='xdpwxbywobypaazjsxtf';
  const host='aws-0-ap-northeast-1.pooler.supabase.com';
  const user='postgres.'+ref;
  assert(config.SUPABASE_PROJECT_REF===ref && config.SPRING_DATASOURCE_USERNAME===user &&
    new URL(config.SPRING_DATASOURCE_URL.slice(5)).hostname===host && config.SPRING_DATASOURCE_PASSWORD,
    'Check the TAEF project and session pooler credentials in .env');
  return {host,user,password:config.SPRING_DATASOURCE_PASSWORD,database:'postgres',port:5432,ssl:{ca:readFileSync(ca)}};
}

// Windows user protection keeps the reusable tenant credential out of plaintext storage.
function protect(value,decode=false){
  const command=decode
    ? '[Net.NetworkCredential]::new("",(ConvertTo-SecureString ([Console]::In.ReadToEnd()))).Password'
    : 'ConvertFrom-SecureString (ConvertTo-SecureString ([Console]::In.ReadToEnd()) -AsPlainText -Force)';
  const env=Object.fromEntries(Object.entries(process.env).filter(([k])=>k.toLowerCase()!=='psmodulepath'));
  return execFileSync('powershell.exe',['-NoProfile','-NonInteractive','-Command',command],
    {env,input:value,encoding:'utf8',windowsHide:true}).trim();
}

export async function storage(dir,local,reset=false){
  const cfg=local || cloudConfig();
  const db=new Client({...cfg,connectionTimeoutMillis:15000,keepAlive:true});
  await db.connect();
  try{
    const lock=await db.query("SELECT pg_try_advisory_lock(220022,221) AS held");
    assert(lock.rows[0].held,'Another Phase 22 launcher is active');
    if(reset){
      const suffix='_archive_'+Date.now();
      await db.query('BEGIN');
      for(const name of ['taef22','nexa22'])
        await db.query('ALTER SCHEMA '+name+' RENAME TO '+name+suffix);
      await db.query('COMMIT');
      console.log('Archived both schemas with suffix',suffix);
      await db.end();
      return;
    }
    await db.query(`BEGIN;
      CREATE SCHEMA IF NOT EXISTS taef22;
      CREATE SCHEMA IF NOT EXISTS nexa22;
      REVOKE ALL ON SCHEMA taef22,nexa22 FROM PUBLIC;
      CREATE TABLE IF NOT EXISTS nexa22.launcher (id int PRIMARY KEY CHECK(id=1), tenant text, seeded boolean DEFAULT false);
      INSERT INTO nexa22.launcher(id) VALUES(1) ON CONFLICT DO NOTHING;
      COMMIT`);
    const migrations=join(dir,'phase22');
    cpSync(join(root,'taef-server/src/main/resources/db/migration'),migrations,{recursive:true});
    const v5=join(migrations,'V5__enable_row_level_security.sql');
    writeFileSync(v5,readFileSync(v5,'utf8').replaceAll("'public'","'taef22'").replaceAll('public.%I','taef22.%I'));
    const address=cfg.host+':'+cfg.port+'/'+cfg.database;
    const jdbc='jdbc:postgresql://'+address+(local?'':'?sslmode=verify-full&sslrootcert='+encodeURIComponent(ca));
    const url='postgresql://'+encodeURIComponent(cfg.user)+':'+encodeURIComponent(cfg.password)+'@'+address;
    return {db, password:cfg.password, url, ca:local?'':ca,
      args:['--spring.datasource.url='+jdbc,'--spring.datasource.username='+cfg.user,
        '--spring.datasource.hikari.connection-init-sql=SET search_path TO taef22',
        '--spring.jpa.properties.hibernate.default_schema=taef22',
        '--spring.flyway.schemas=taef22','--spring.flyway.default-schema=taef22',
        '--spring.flyway.locations=filesystem:'+migrations.replaceAll('\\','/'),
        '--taef.recovery.ready-file='+join(dir,'shop.ready')],
      async identity(create){
        const saved=(await db.query('SELECT tenant FROM nexa22.launcher WHERE id=1')).rows[0].tenant;
        if(saved)return JSON.parse(local?saved:protect(saved,true));
        if(!local)assert.equal(protect(protect('probe'),true),'probe');
        // Recover an interrupted first registration before creating another tenant.
        const pending=await db.query("SELECT app_id FROM taef22.apps WHERE name='Nexa' AND owner_email='baseline@example.test'");
        assert(pending.rowCount<=1,'Multiple Nexa tenants require operator review');
        const {rawApiKey,appId}=await create(pending.rows[0]?.app_id);
        assert(rawApiKey && appId);
        const data=JSON.stringify({rawApiKey,appId});
        await db.query('UPDATE nexa22.launcher SET tenant=$1 WHERE id=1',[local?data:protect(data)]);
        return {rawApiKey,appId};
      }
    };
  }catch(error){await db.end();throw error}
}
if(process.argv[2]==='--archive')await storage(null,null,true);
