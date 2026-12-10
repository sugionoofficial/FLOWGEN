// Isolated PostgreSQL tests. Vault, pgcrypto, cron and pg_net are boundary stubs:
// this exercises SQL/state/RLS, NOT production encryption or actual scheduling.
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { randomUUID, randomBytes, createHash } from 'node:crypto';
import assert from 'node:assert/strict';
process.on('uncaughtException', e => { console.error(e.message, e.where || ''); process.exit(1); });
const db = new PGlite(); let checks = 0;
const ok = (v, label) => { assert.ok(v, label); console.log(`ok ${++checks} - ${label}`); };
const uid = randomUUID(), other = randomUUID(), staff = randomUUID();
const hex = () => randomBytes(32).toString('hex');
await db.exec(`create role anon; create role authenticated; create role service_role;
create schema private; create schema auth; create schema extensions; create schema vault; create schema cron; create schema net;
create table auth.users(id uuid primary key); create table public.user_roles(user_id uuid,role text);
grant usage on schema public,private to anon,authenticated,service_role;
create function extensions.gen_random_bytes(n integer) returns bytea language sql as $$select substring(decode(repeat(replace(gen_random_uuid()::text,'-',''),4),'hex'),1,n)$$;
create function extensions.digest(v text, a text) returns bytea language sql as $$select sha256(convert_to(v,'UTF8'))$$;
create function extensions.pgp_sym_encrypt(v text,k text,opt text) returns bytea language sql as $$select convert_to(v,'UTF8')$$;
create function extensions.pgp_sym_decrypt(v bytea,k text) returns text language sql as $$select convert_from(v,'UTF8')$$;
create table vault.secrets(id uuid default gen_random_uuid(),name text,secret text);
create view vault.decrypted_secrets as select name,secret as decrypted_secret from vault.secrets;
create function vault.create_secret(v text,n text) returns uuid language plpgsql as $$declare x uuid; begin insert into vault.secrets(name,secret) values(n,v) returning id into x;return x;end$$;
create table cron.jobs(name text,schedule text,command text);
create function cron.schedule(n text,s text,c text) returns bigint language plpgsql as $$begin insert into cron.jobs values(n,s,c);return 1;end$$;
create table net.http_request_queue(id bigint generated always as identity primary key,url text,body jsonb,headers jsonb);
create table net._http_response(id bigint,content text);
create view net.requests as select url,body,headers from net.http_request_queue;
create function net.http_post(url text,headers jsonb,body jsonb,timeout_milliseconds integer) returns bigint language plpgsql as $$begin insert into net.http_request_queue(url,body,headers) values(url,body,headers);return 1;end$$;
`);
await db.query('insert into auth.users values($1),($2),($3)', [uid,other,staff]);
await db.query("insert into public.user_roles values($1,'admin')", [staff]);
await db.exec(readFileSync(new URL('../supabase/migrations/20261210003000_tiktok_connected_reply.sql', import.meta.url), 'utf8'));
// Reproduce the pre-existing permissive extension ACLs without real secrets.
await db.exec(`grant usage on schema net to anon,authenticated,service_role;
grant all on net.http_request_queue,net._http_response to public,anon,authenticated;`);
await db.exec(readFileSync(new URL('../supabase/migrations/20261210004000_tiktok_network_privacy.sql', import.meta.url), 'utf8'));
await db.exec(readFileSync(new URL('../supabase/migrations/20261210005000_tiktok_worker_tickets.sql', import.meta.url), 'utf8'));

async function roleQuery(role, sql, args = []) { await db.exec(`set role ${role}`); try { return (await db.query(sql,args)).rows; } finally { await db.exec('reset role'); } }
const rpc = async (action, user = uid, data = {}) => (await roleQuery('service_role','select public.tiktok_runtime($1,$2,$3) r',[action,user,JSON.stringify(data)]))[0].r;
async function rejects(promise, pattern, label) { await assert.rejects(promise, pattern); ok(true,label); }
for (const role of ['anon','authenticated']) {
  await rejects(roleQuery(role,"select public.tiktok_runtime('configuration')"), /permission/, `${role} cannot call credential RPC`);
  await rejects(roleQuery(role,"select public.claim_tiktok_worker_ticket($1)",[hex()]), /permission/, `${role} cannot directly claim a worker ticket`);
  for (const table of ['tiktok_app','tiktok_connections','tiktok_oauth','tiktok_campaigns','tiktok_jobs','tiktok_posts','tiktok_send_budget','tiktok_worker_tickets']) {
    await rejects(roleQuery(role,`select * from private.${table}`),/permission/,`${role} cannot read ${table}`);
    await rejects(roleQuery(role,`delete from private.${table}`),/permission/,`${role} cannot mutate ${table}`);
  }
}
for (const role of ['anon','authenticated']) for (const table of ['http_request_queue','_http_response']) {
  await rejects(roleQuery(role,`select * from net.${table}`),/permission/,`${role} cannot read server network credentials/responses`);
  await rejects(roleQuery(role,`delete from net.${table}`),/permission/,`${role} cannot tamper with queued server requests/responses`);
}
await roleQuery('service_role',"insert into net.http_request_queue(headers) values ('{}')");
ok((await roleQuery('service_role','select count(*)::int n from net.http_request_queue'))[0].n===1,'server-only network access remains available');
await roleQuery('service_role','delete from net.http_request_queue');
// Hosted Supabase owns pg_net tables as supabase_admin: postgres REVOKE may be
// a warning/no-op. Test the ticket protocol even with PUBLIC queue access.
await db.exec('grant all on net.http_request_queue,net._http_response to public');
ok((await db.query("select count(*)::int n from vault.secrets where name='flowgen_tiktok_worker'")).rows[0].n===0,'legacy permanent worker credential retired');
ok((await rpc('status')).ready === false, 'configuration starts disabled; not a fake ready connection');
await rejects(rpc('admin_save',uid,{}),/staff_required/,'ordinary user cannot configure integration');
const app = { client_id:'approved-app-fixture',client_secret:'private-fixture-secret',authorize_url:'https://www.tiktok.com/v2/auth/authorize/',enabled:true,approved:true };
await rejects(rpc('admin_save',staff,{...app,approved:false}),/configuration_incomplete/,'enable requires explicit approval attestation');
const admin = await rpc('admin_save',staff,app);
ok(admin.enabled && admin.secret_set && !JSON.stringify(admin).includes('private-fixture-secret'),'admin read is write-only for app secret');
const state=hex(), browser=hex(), proof=hex(), ticket=hex();
await rpc('oauth_create',uid,{state_hash:state,proof_hash:proof});
await rejects(rpc('oauth_consume',null,{state_hash:state,browser_hash:browser}),/invalid_oauth_state/,'callback requires browser initiation');
await rpc('oauth_start',null,{state_hash:state,browser_hash:browser});
await rejects(rpc('oauth_start',null,{state_hash:state,browser_hash:browser}),/invalid_oauth_state/,'start link is single-use');
await rejects(rpc('oauth_consume',null,{state_hash:state,browser_hash:hex()}),/invalid_oauth_state/,'wrong browser cookie rejected');
await rpc('oauth_consume',null,{state_hash:state,browser_hash:browser});
await rejects(rpc('oauth_consume',null,{state_hash:state,browser_hash:browser}),/invalid_oauth_state/,'callback cannot be replayed');
const tokens={open_id:'fixture-open-id',display_name:'Test account',username:'',access_token:'private-access-fixture',refresh_token:'private-refresh-fixture',expires_in:86400,refresh_expires_in:31536000,scopes:['video.list','comment.list','comment.list.manage']};
await rpc('oauth_stage',uid,{state_hash:state,ticket_hash:ticket,tokens});
ok((await rpc('status')).connection===null,'callback alone does not connect account (native completion required)');
await rejects(rpc('oauth_complete',other,{ticket_hash:ticket,proof_hash:proof}),/invalid_oauth_state/,'native ticket cannot be completed by another user');
await rejects(rpc('oauth_complete',uid,{ticket_hash:ticket,proof_hash:hex()}),/invalid_oauth_state/,'native device proof is required');
await rpc('oauth_complete',uid,{ticket_hash:ticket,proof_hash:proof});
await rejects(rpc('oauth_complete',uid,{ticket_hash:ticket,proof_hash:proof}),/invalid_oauth_state/,'completion ticket single use');
let status=await rpc('status'); const cid=status.connection.id;
ok(!JSON.stringify(status).includes('private-access') && !JSON.stringify(status).includes('private-refresh') && !status.campaign.enabled,'connection status reveals no token and defaults paused');
await rejects(rpc('acquire',other,{connection_id:cid,lease:randomUUID()}),/not_owner/,'forged connection ID cannot cross ownership');
let lease=randomUUID();
const srpc=(action,data={})=>rpc(action,uid,{...data,connection_id:cid,lease});
await srpc('acquire');
await rejects(rpc('acquire',uid,{lease:randomUUID()}),/busy/,'only one worker/manual request leases account');
await rejects(rpc('disconnect'),/busy/,'cannot delete token during an in-flight worker/send');
await srpc('cache_posts',{posts:[{id:'1001',caption:'Test product',share_url:'https://www.tiktok.com/@fixture/video/1001'}]});
const settings={video_ids:['1001'],mode:'auto',model:'@cf/test',tone:'friendly',language:'id',brand_facts:'Tersedia warna hitam dan putih.',daily_limit:2,consent:true,auto_consent:true};
await rejects(rpc('campaign_save',uid,{...settings,video_ids:['9999']}),/post_not_owned/,'arbitrary/non-owned post rejected');
await rejects(rpc('campaign_save',uid,{...settings,auto_consent:false}),/automatic_consent_required/,'auto mode requires explicit send consent');
await rpc('campaign_save',uid,settings);
const time=Math.ceil(Date.now()/1000);
await srpc('ingest',{comments:[{id:'2001',video_id:'1001',text:'Tersedia warna apa?',time,caption:'Product'}, {id:'2002',video_id:'1001',text:'old',time:time-1000},{id:'2003',video_id:'9999',text:'not selected',time}]});
await srpc('ingest',{comments:[{id:'2001',video_id:'1001',text:'Tersedia warna apa?',time}]});
status=await rpc('status');ok(status.jobs.length===1,'ingestion deduplicates and excludes old automatic/non-selected comments');
let job=await srpc('next_job'); const jid=job.id;
await srpc('draft_save',{job_id:jid,text:'Tersedia hitam dan putih.',note:'safe'});
await rejects(srpc('begin_send',{job_id:jid,text:'x',automatic:true,safe:false}),/campaign_paused/,'unsafe classification cannot auto-send');
await rpc('pause');
await rejects(srpc('begin_send',{job_id:jid,text:'x',automatic:true,safe:true}),/campaign_paused/,'pause rechecked immediately before send');
await rejects(srpc('begin_send',{job_id:jid,text:'x',automatic:false,confirmed:false}),/review_required/,'manual send requires explicit confirmation');
await srpc('begin_send',{job_id:jid,text:'Tersedia hitam dan putih.',automatic:false,confirmed:true});
await rejects(srpc('begin_send',{job_id:jid,text:'x',automatic:false,confirmed:true}),/already_processed/,'double tap/send retry cannot publish twice');
await srpc('release'); lease=randomUUID(); await srpc('acquire');
ok((await srpc('job_get',{job_id:jid})).state==='uncertain','crash after send admission becomes uncertain on next lease');
await rejects(srpc('begin_send',{job_id:jid,text:'x',automatic:false,confirmed:true}),/already_processed/,'uncertain delivery never becomes retryable');
await srpc('reconcile',{job_id:jid,reply_id:'9001'});
ok((await srpc('job_get',{job_id:jid})).state==='sent','read-only provider reconciliation can confirm uncertain job');
await rpc('campaign_save',uid,{...settings,mode:'review'});
await srpc('ingest',{comments:[{id:'2004',video_id:'1001',text:'hello',time},{id:'2005',video_id:'1001',text:'hi',time}]});
job=await srpc('next_job');await srpc('draft_save',{job_id:job.id,text:'Different answer'});
await rejects(srpc('begin_send',{job_id:job.id,text:'Different answer',automatic:false,confirmed:true}),/send_limit/,'two-minute gap applies across all sends');
await db.exec("update private.tiktok_send_budget set last_send_at=now()-interval '3 minutes'");
await rejects(srpc('begin_send',{job_id:job.id,text:'  TERSEDIA hitam dan putih.',automatic:false,confirmed:true}),/duplicate_reply/,'duplicate text normalized across case/whitespace');
await srpc('begin_send',{job_id:job.id,text:'Different answer',automatic:false,confirmed:true});await srpc('finish_send',{job_id:job.id,state:'failed',note:'rejected'});
await db.exec("update private.tiktok_send_budget set last_send_at=now()-interval '3 minutes'");
await rejects(srpc('begin_send',{job_id:job.id,text:'Another answer',automatic:false,confirmed:true}),/send_limit/,'daily attempt cap includes failures (no retry loophole)');
await db.exec("update private.tiktok_send_budget set utc_day=utc_day-1");
await srpc('begin_send',{job_id:job.id,text:'Another answer',automatic:false,confirmed:true});await srpc('finish_send',{job_id:job.id,state:'sent',reply_id:'9002'});
ok((await db.query('select attempts from private.tiktok_send_budget where user_id=$1',[uid])).rows[0].attempts===1,'UTC day rollover resets send attempt budget');
const oldJob=await srpc('next_job'); await rpc('campaign_save',uid,{...settings,mode:'auto'});
ok((await srpc('job_get',{job_id:oldJob.id})).state==='review','rule changes move queued work to human review');
await rejects(srpc('begin_send',{job_id:oldJob.id,text:'stale',automatic:true,safe:true}),/campaign_paused/,'old revision cannot auto-send under new settings');
await srpc('release');
await db.exec("update private.tiktok_jobs set created_at=now()-interval '31 days'");
await db.exec('select private.tiktok_tick()');
ok((await db.query("select count(*)::int n from private.tiktok_jobs where comment_text<>'' or reply_text<>''")).rows[0].n===0,'30-day cleanup removes content while retaining dedupe keys');
ok((await db.query('select count(*)::int n from net.requests')).rows[0].n===1,'enabled campaign scheduled by local pg_net stub');
await db.exec('select private.tiktok_tick()');
ok((await db.query('select count(*)::int n from net.requests')).rows[0].n===1,'scheduler spaces each account at least five minutes apart');
const claim=async ticket=>(await roleQuery('service_role','select public.claim_tiktok_worker_ticket($1) r',[ticket]))[0].r;
const queued=(await roleQuery('anon','select body,headers from net.http_request_queue'))[0];
ok(Object.keys(queued.body).join(',')==='ticket' && /^[a-f0-9]{64}$/.test(queued.body.ticket),'readable queue contains only an opaque ticket, not user or connection IDs');
assert.deepEqual(queued.headers,{'Content-Type':'application/json'});ok(true,'no reusable secret or authorization header enters pg_net');
const bound=(await db.query('select * from private.tiktok_worker_tickets')).rows[0];
ok(bound.ticket_hash===createHash('sha256').update(queued.body.ticket).digest('hex') && bound.ticket_hash!==queued.body.ticket,'private ticket stores only SHA-256, not raw bearer');
ok(new Date(bound.expires_at).getTime()<=Date.now()+120001,'worker ticket lifetime capped at two minutes');
await db.exec('update private.tiktok_campaigns set next_poll_at=now(); select private.tiktok_tick()');
ok((await db.query('select count(*)::int n from net.requests')).rows[0].n===1,'manual reschedule cannot stack unconsumed tickets for one account');
ok(await claim(hex())===null,'unknown/tampered ticket does not resolve a private owner');
assert.deepEqual(await claim(queued.body.ticket),{user_id:uid,connection_id:cid});ok(true,'service resolves only the scheduled owner and connection');
ok(await claim(queued.body.ticket)===null,'atomic consumption prevents ticket replay');
async function scheduleTicket(){
  await db.exec('update private.tiktok_campaigns set next_poll_at=now(); select private.tiktok_tick()');
  return (await db.query('select body from net.http_request_queue order by id desc limit 1')).rows[0].body.ticket;
}
let pendingTicket=await scheduleTicket();
await db.exec("update private.tiktok_worker_tickets set expires_at=clock_timestamp()-interval '1 second'");
ok(await claim(pendingTicket)===null,'expired ticket cannot start work');
await db.exec('select private.tiktok_tick()');
ok((await db.query('select count(*)::int n from private.tiktok_worker_tickets')).rows[0].n===0,'cron removes expired worker tickets');
pendingTicket=await scheduleTicket();await rpc('pause');
ok(await claim(pendingTicket)===null,'pause invalidates a queued ticket before account access');
await rpc('campaign_save',uid,settings);
pendingTicket=await scheduleTicket();await rpc('campaign_save',uid,{...settings,mode:'review'});
ok(await claim(pendingTicket)===null,'rule revision changes invalidate queued tickets even if still enabled');
pendingTicket=await scheduleTicket();await rpc('admin_save',staff,{...app,client_secret:''});
ok(await claim(pendingTicket)===null,'app revision changes invalidate queued tickets');
pendingTicket=await scheduleTicket();

await rpc('admin_save',staff,{...app,client_secret:'',enabled:false});
ok(!(await rpc('status')).campaign.enabled,'admin kill switch pauses all campaigns');
ok(await claim(pendingTicket)===null,'admin kill switch also rejects previously scheduled tickets');
await rpc('admin_save',staff,{...app,client_secret:''});await rpc('campaign_save',uid,settings);await scheduleTicket();
await rpc('disconnect');
ok((await rpc('status')).connection===null && (await db.query('select count(*)::int n from private.tiktok_jobs')).rows[0].n===0,'disconnect cascades tokens/posts/settings/content/history');
ok((await db.query('select count(*)::int n from private.tiktok_worker_tickets')).rows[0].n===0,'disconnect also deletes any unconsumed worker ticket');
ok((await db.query('select count(*)::int n from private.tiktok_send_budget where user_id=$1',[uid])).rows[0].n===1,'anti-abuse send budget survives disconnect');
ok((await db.query("select bool_and(relrowsecurity) ok from pg_class where relnamespace='private'::regnamespace and relkind='r'")).rows[0].ok,'all private tables enforce RLS');
await db.query('delete from auth.users where id=$1',[uid]);
ok((await db.query('select count(*)::int n from private.tiktok_send_budget where user_id=$1',[uid])).rows[0].n===0,'account deletion removes budget');
console.log(`\n${checks} TikTok connected SQL checks passed; no network or production writes.`);
await db.close();
