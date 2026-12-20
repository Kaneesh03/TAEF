import {useState,useEffect} from "react";
import {Activity,Boxes,CreditCard,PackageCheck,ShieldCheck,Clock3,StepBack,StepForward,Pause,Play,RotateCcw,ArrowUpRight,TriangleAlert,ReceiptText} from "lucide-react";
import type {AuditTimelineEntry,TransactionAuditData,TransactionItem} from "./types";
import {api} from "./api";

const sources=[["payment","Payment",CreditCard],["inventory","Inventory",Boxes],["order","Order",ReceiptText]] as const;
const label=(s:string)=>s.replaceAll("_"," ").toLowerCase();
const pct=(n:number|null|undefined)=>n==null?"—":(100*n).toFixed(1)+"%";
export const tone=(s:string)=>["COMPLETED","SUCCESS"].includes(s)?"mint":["MANUAL_ESCALATION","FAILED"].includes(s)?"red":s==="COMPENSATED"?"gold":"blue";
const time=(stamp:string)=>new Date(stamp).toLocaleTimeString([],{hour12:false});
function observations(events:AuditTimelineEntry[],current:boolean){
  const map=new Map<string,AuditTimelineEntry>();
  for(const e of events)if(e.details?.sourceId && (!current||e.details.inCurrentBatch!==false))
    map.set(String(e.details.sourceId).split(":").pop()!.toLowerCase(),e);
  return map;
}
function reading(e?:AuditTimelineEntry){
  if(!e)return {state:"Waiting",age:null,trust:null,weight:null};
  const d=e.details!;
  const age=Math.max(0,(Date.parse(String(d.asOf))-Date.parse(e.timestamp))/1000);
  const trust=Number(d.reliabilityAtCapture);
  return {state:String(d.reportedState),age:Number.isFinite(age)?age:null,trust,
    weight:Number.isFinite(age)&&typeof d.decayRate==="number"?Math.min(1,trust)*Math.exp(-age*d.decayRate):null};
}

function Network({events,state,replay=false}:{events:AuditTimelineEntry[];state:string;replay?:boolean}){
  const seen=observations(events,!replay);
  const Icon=state==="COMPLETED"?PackageCheck:state==="MANUAL_ESCALATION"?TriangleAlert:Clock3;
  const latest=events.at(-1);
  return <div className="network">
    <div className="nodes">{sources.map(([key,title,Symbol])=>{
      const e=seen.get(key),r=reading(e);
      return <div className={'node '+(e?tone(r.state):"muted")} key={key} title={e?e.description+" · "+time(e.timestamp):"Awaiting evidence"}>
        <Symbol size={17}/><span>{title}<small>{e?label(r.state):"Waiting"}</small></span><b>{pct(r.trust)}</b>
      </div>
    })}</div>
    <svg className="paths" viewBox="0 0 100 180" preserveAspectRatio="none" aria-hidden="true">
      {sources.map(([k],i)=>{
        const event=seen.get(k);
        const path="M0 "+(i*66+24)+" C50 "+(i*66+24)+" 50 90 100 90";
        return <g key={k} className={event?tone(reading(event).state):"muted"}><path d={path}/>{event&&<path className="signal" key={event.timestamp} d={path}/>}</g>
      })}
    </svg>
    <div className={'hub '+(seen.size?'lit':'')} key={latest?.timestamp}><span aria-hidden="true" className="stack3d"><i/><i/><i/></span><ShieldCheck size={28}/><strong>TAEF</strong><small>Fusion</small></div>
    <svg className={'paths '+tone(state)} viewBox="0 0 100 180" preserveAspectRatio="none" aria-hidden="true"><path d="M0 90H100"/>{seen.size>0&&<path className="signal" key={state} d="M0 90H100"/>}</svg>
    <div className={'outcome '+tone(state)}><Icon size={23}/><strong>{label(state)}</strong><small>{replay?"Recorded state":"Current state"}</small></div>
  </div>
}

export function Replay({audit}:{audit:TransactionAuditData}){
  const [events]=useState(()=>audit.timeline.filter(e=>e.category==="RECORDED_FACT" || e.eventType==="STATE_TRANSITION"));
  const [index,setIndex]=useState(0);
  const [playing,play]=useState(false);
  const [speed,setSpeed]=useState(1);
  const last=events.length-1;
  useEffect(()=>{
    if(!playing)return;
    if(index>=last){play(false);return}
    const timer=setTimeout(()=>setIndex(i=>i+1),1600/speed);
    return ()=>clearTimeout(timer);
  },[index,playing,speed,last]);
  if(!events.length)return <p>No recorded events to replay.</p>;
  const shown=events.slice(0,index+1),event=events[index];
  const state=String([...shown].reverse().find(e=>e.details?.toState)?.details?.toState??"CREATED");
  function jump(i:number){play(false);setIndex(i)}
  return <section className="replay">
    <div className="row24"><h3>Transaction replay</h3><span className="chip24 blue">Read only · {index+1} / {events.length}</span></div>
    <Network events={shown} state={state} replay/>
    <div className="player"><button title="Restart" onClick={()=>jump(0)}><RotateCcw/></button><button title="Previous event" disabled={!index} onClick={()=>jump(index-1)}><StepBack/></button>
      <button className="primary24" aria-label={playing?"Pause":"Play"} onClick={()=>{if(index===last)setIndex(0);play(!playing)}}>{playing?<Pause/>:<Play/>}</button>
      <button title="Next event" disabled={index===last} onClick={()=>jump(index+1)}><StepForward/></button>
      <input type="range" aria-label="Event" min="0" max={last} value={index} onChange={e=>jump(+e.target.value)}/>
      <select aria-label="Replay speed" value={speed} onChange={e=>setSpeed(+e.target.value)}>{[0.5,1,2,4].map(n=><option key={n} value={n}>{n}×</option>)}</select>
    </div>
    <p className="event24"><time>{new Date(event.timestamp).toLocaleString()}</time> {event.description}</p>
    <p className="hint24">Events advance at a fixed pace. Timestamps show when they occurred. Replay never submits a payment.</p>
  </section>
}

export function LiveFlow({app,tx,inspect,replay,refresh,revision}:{app:string;tx?:TransactionItem;inspect:(id:string)=>void;replay:(id:string)=>void;refresh:boolean;revision:number}){
  const [snapshot,setSnapshot]=useState<TransactionAuditData>();
  const [problem,fail]=useState(false);
  const id=tx?.transactionId;
  useEffect(()=>{
    if(!id||!app)return;
    let active=true,timer:number;
    async function read(){
      try{
        const a=await api.getTransactionAudit(app,id!);
        if(!active)return;
        setSnapshot(a);fail(false);
        if(["COMPLETED","COMPENSATED","MANUAL_ESCALATION"].includes(a.transaction.status))return;
      }catch{if(active)fail(true)}
      if(active && refresh)timer=window.setTimeout(read,2500);
    }
    read();
    return ()=>{active=false;clearTimeout(timer)};
  },[app,id,tx?.currentState,refresh,revision]);
  const audit=snapshot?.transaction.transactionId===id?snapshot:undefined;
  const events=audit?.timeline??[];
  const rows=observations(events,true);
  const fit=audit?.latestFusion,decision=audit?.latestDecision;
  const score=fit?.confidence;
  return <div className="flow24">
    <section className="panel24">
      <div className="row24"><h2><Activity/>Transaction flow</h2><button className="secondary24" disabled={!tx} onClick={()=>tx&&replay(tx.transactionId)}><Play size={14}/>Replay</button></div>
      <div className="row24 detail24"><span>{tx?.orderId||"Waiting for a transaction"}</span><span>{tx?time(tx.createdAt)+" · "+tx.retryCount+(tx.retryCount===1?" retry":" retries"):""}</span></div>
      <Network events={events} state={tx?.currentState??"IDLE"}/>
      <div className="row24 foot24"><span>{problem?"Audit unavailable":tx?"Participant trust at capture":"Place an order to start monitoring"}</span>
        <button className="link24" disabled={!id} onClick={()=>id&&inspect(id)}>Audit &amp; Fusion <ArrowUpRight size={15}/></button></div>
    </section>
    <section className="panel24">
      <div className="row24"><h2><ShieldCheck/>Evidence fusion</h2><span className="hint24">{fit?.evidenceCount??0} observations</span></div>
      <div className="score24">
        <div className="gauge24" style={{background:'conic-gradient(var(--amber) '+(score??0)*360+'deg,#29313e 0)'}}><strong>{pct(score)}</strong></div>
        <div><small>Confidence at audit</small><strong>{decision?.decision?label(decision.decision):"Awaiting evidence"}</strong><small>Threshold {pct(decision?.appliedThreshold)}</small></div>
      </div>
      <div className="weights24"><div><span>Source</span><span>Age</span><span>Trust</span><span>Weight</span></div>
        {sources.map(([key,name])=>{
          const r=reading(rows.get(key));
          return <div key={key}><span>{name}</span><span>{r.age==null?"—":r.age>3600?(r.age/3600).toFixed(1)+"h":r.age.toFixed(1)+"s"}</span><span>{pct(r.trust)}</span><span><i style={{width:pct(r.weight??0)}}/>{pct(r.weight)}</span></div>
        })}
      </div>
      <details className="hint24"><summary>How was this calculated?</summary>
        <p>Weight is trust at capture multiplied by exponential time decay. Scores combine all current observations. The recorded outcome stays fixed when confidence changes with age.</p>
        <p>{decision?.reason}</p>
      </details>
    </section>
  </div>
}
