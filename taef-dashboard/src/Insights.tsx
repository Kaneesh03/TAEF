import {useState,useEffect} from "react";
import {ChartNoAxesColumn,Radio,ArrowUpRight} from "lucide-react";
import {getStoredSessionToken} from "./api";
import type {ParticipantConfig} from "./types";
type Row={id:string;number:string;state:string;created:string;seconds:number|null;uncertain:boolean;conflict:boolean;escalated:boolean;duplicates:number;lab:boolean};
type Stats={appId:string;rows:Row[];trust:{source_id:string;reliability_score:number;last_updated:string;reported_state:string|null;captured_at:string|null}[]};
export function summarize(rows:Row[]){
  const uncertain=rows.filter(r=>r.uncertain);
  const auto=uncertain.filter(r=>!r.escalated && ['COMPLETED','COMPENSATED'].includes(r.state));
  const durations=auto.flatMap(r=>r.seconds!=null && r.seconds>=0?[r.seconds]:[]);
  const rate=(a:number,b:number)=>b?(100*a/b).toFixed(1)+"%":"—";
  return [
    ["Auto recovery",rate(auto.length,uncertain.length),auto.length+" of "+uncertain.length+" uncertain"],
    ["Avg. recovery",durations.length?(durations.reduce((a,b)=>a+b,0)/durations.length).toFixed(1)+"s":"—","First doubt to auto resolution"],
    ["Replays handled",String(rows.reduce((a,r)=>a+r.duplicates,0)),"Checkout and notification repeats"],
    ["Escalation rate",rate(rows.filter(r=>r.escalated).length,rows.length),"Ever sent for review"],
    ["Conflict rate",rate(rows.filter(r=>r.conflict).length,rows.length),"Mixed results in one batch"]
  ];
}
export default function Insights({app,refresh,participants,inspect,revision}:{app:string;refresh:boolean;participants:ParticipantConfig[];inspect:(id:string)=>void;revision:number}){
  const [data,set]=useState<Stats>();
  const [filter,choose]=useState("All");
  const [span,range]=useState(24);
  const [slot,pick]=useState<number>();
  const [error,fail]=useState(false);
  useEffect(()=>{
    if(!app)return;
    const controller=new AbortController();
    let timer:number;
    async function load(){
      try{
        const r=await fetch("/api/live/analytics",{signal:controller.signal,headers:{Authorization:"Bearer "+getStoredSessionToken()},cache:"no-store"});
        if(!r.ok||!r.headers.get("content-type")?.includes("json"))throw Error();
        const body:Stats=await r.json();
        if(!controller.signal.aborted&&body.appId===app){set(body);fail(false)}
        else fail(true);
      }catch{if(!controller.signal.aborted)fail(true)}
      if(refresh&&!controller.signal.aborted)timer=window.setTimeout(load,20000);
    }
    load();return ()=>{controller.abort();clearTimeout(timer)};
  },[app,refresh,revision]);
  const rows=(data?.appId===app?data.rows:[]).filter(r=>filter==="All"||r.lab===(filter==="Lab"));
  const step=span*3600000/24;
  const end=Date.now();
  const buckets=Array.from({length:24},(_,i)=>{
    const start=end-(24-i)*step;
    return {start,items:rows.filter(r=>+r.created>=start && +r.created<start+step)};
  });
  const peak=Math.max(1,...buckets.map(b=>b.items.length));
  const count=buckets.reduce((n,b)=>n+b.items.length,0);
  const date=(ts:number)=>new Date(ts).toLocaleString([],{month:"short",day:"numeric",hour:"2-digit",minute:"2-digit",second:span<1?"2-digit":undefined});
  return <section id="insights" className="panel24">
    <div className="row24"><h2><ChartNoAxesColumn/>Recovery analytics</h2>
      <div className="switch24">{["All","Standard","Lab"].map(f=><button key={f} aria-pressed={filter===f} onClick={()=>{choose(f);pick(undefined)}}>{f}</button>)}</div>
    </div>
    {error && <p className="hint24">{data?"Refresh failed. Showing the previous snapshot.":"Extended analytics require the Nexa Razorpay launcher."}</p>}
    {data&&<>
      <p className="hint24">Showing {rows.length} of the latest {data.rows.length} transactions · up to 100 orders</p>
      <div className="kpis24">{summarize(rows).map(([label,value,desc])=><div key={label}><span>{label}</span><strong>{value}</strong><small>{desc}</small></div>)}</div>
      <div className="row24"><h3>Throughput · {(count/span).toFixed(2)} orders/h</h3>
        <select aria-label="Throughput interval" value={span} onChange={e=>{range(+e.target.value);pick(undefined)}}>{[0.25,1,24,168].map(h=><option key={h} value={h}>Last {h===0.25?"15 min":h===168?"7 days":h+"h"}</option>)}</select></div>
      <div className="bars24">{buckets.map((b,i)=><button key={i} aria-pressed={slot===i} title={date(b.start)+" · "+b.items.length+" orders"} aria-label={date(b.start)+" · "+b.items.length+" orders"} onClick={()=>pick(slot===i?undefined:i)}><i style={{height:Math.max(2,b.items.length*100/peak)+"%"}}/></button>)}</div>
      <div className="row24 hint24"><span>{date(buckets[0].start)}</span><span>{slot==null?"Select a bar for orders":date(buckets[slot].start)+" · "+buckets[slot].items.length+" orders"}</span><span>Now</span></div>
      {slot!=null && <div className="drill24">{buckets[slot].items.map(r=><button className="link24" key={r.id} onClick={()=>inspect(r.id)}>{r.number} <ArrowUpRight size={14}/></button>)}</div>}
    </>}
    <div className="row24" id="services"><h2><Radio/>Participant reliability</h2><small>Last evidence and learned trust · refreshes every 20s when live</small></div>
    <div className="trust24">{participants.map(p=>{
      const entry=data?.trust.find(t=>t.source_id.endsWith(":"+p.participantId));
      const value=entry?.reliability_score??p.initialReliability;
      return <div key={p.participantId}><div className="row24"><strong>{p.participantId}</strong><span>{(value*100).toFixed(1)}%</span></div>
        <meter min="0" max="1" value={value} aria-label={p.participantId+" reliability"}/>
        <small className={entry?.reported_state==="UNKNOWN"?"text-amber-300":"text-emerald-300"}>{entry?.captured_at?"● "+(entry.reported_state==="UNKNOWN"?"Inconclusive":"Reported")+" · "+entry.reported_state+" · "+date(Date.parse(entry.captured_at)):"No observations"}</small>
        <small>{entry?"Trust updated "+date(Date.parse(entry.last_updated)):"Configured starting value"}</small></div>
    })}</div>
  </section>
}
