import {useEffect,useState} from "react";
import {getStoredSessionToken} from "./api";

type Case={id:string;number:string;amount:number;retries:number;evidence:string|null};
type Entry={request_id:string;number:string;transaction_id:string;operator_name:string;action:string;
  evidence:string;result:string;created_at:string;remarks:string;state:string};
type Queue={queue:Case[];history:Entry[]};
const endpoint="/api/live/review";
const auth=()=>({Authorization:"Bearer "+getStoredSessionToken()});
const actions={VERIFY:"Re-verify payment",RETRY:"Retry recovery",APPROVE:"Approve",REJECT:"Reject",HOLD:"Keep under review"};
const messages:Record<string,string>={
  HELD:"Kept under review.",CHECKED:"Payment check recorded.",BLOCKED:"Evidence does not support this action. The order stays under review.",
  QUEUED:"Sent to TAEF for recovery. Follow the transaction in Audit & Fusion.",
  CHECK_PREVIOUS_DELIVERY:"Review the earlier delivery attempt before proceeding.",
  CHECK_STOCK_OR_LEDGER:"Check the reserved items and payment ledger before proceeding."
};
export default function ReviewQueue({inspect,refresh}:{inspect:(id:string)=>void;refresh:boolean}){
  const [data,setData]=useState<Queue>();
  const [selected,select]=useState("");
  const [remarks,note]=useState("");
  const [message,report]=useState("");
  const [busy,setBusy]=useState(false);
  const [offline,setOffline]=useState(false);
  const [revision,reload]=useState(0);
  useEffect(()=>{
    const controller=new AbortController();
    let timer:number;
    async function read(){
      try{
        const r=await fetch(endpoint,{headers:auth(),cache:"no-store",signal:controller.signal});
        if(!r.ok)throw Error();
        const next:Queue=await r.json();
        if(!controller.signal.aborted){setData(next);setOffline(false)}
      }catch{if(!controller.signal.aborted)setOffline(true)}
      if(refresh&&!controller.signal.aborted)timer=window.setTimeout(read,5000);
    }
    read();
    return ()=>{controller.abort();clearTimeout(timer)};
  },[refresh,revision]);
  const current=data?.queue.find(o=>o.id===selected);
  async function act(action:keyof typeof actions){
    if(!current||busy||!remarks.trim())return;
    if(["APPROVE","REJECT","RETRY"].includes(action) &&
      !window.confirm(actions[action]+" for "+current.number+"? TAEF will check payment and inventory again."))return;
    setBusy(true);report("");
    try{
      const r=await fetch(endpoint,{method:"POST",headers:{...auth(),"Content-Type":"application/json"},
        body:JSON.stringify({action,remarks,id:current.id,requestId:crypto.randomUUID()})});
      const result=await r.json();
      if(!r.ok)throw Error(result.error||"Cannot process this review.");
      report(current.number+" · "+result.evidence+" · "+messages[result.result]);
      if(result.result==="QUEUED"){select("");note("")}
    }catch(error){report(error instanceof Error?error.message:"Refresh the queue and check history.")}
    finally{setBusy(false);reload(v=>v+1)}
  }
  const control="rounded-lg border border-neutral-700 bg-neutral-950 px-3 py-2 text-sm";
  return <section aria-label="Manual review" className="border-t border-neutral-700 pt-4 space-y-3">
    <div className="flex flex-wrap items-center gap-3">
      <h2 className="font-semibold">Manual review <span className="text-amber-400">{data?.queue.length??"…"}</span></h2>
      <button className="ml-auto text-xs text-neutral-300 underline" onClick={()=>reload(v=>v+1)}>Refresh queue</button>
    </div>
    {offline && <p role="alert" className="text-rose-300">Queue unavailable. Refresh or sign in again.</p>}
    {data?.queue.length===0 && <p className="text-neutral-400">No orders awaiting review.</p>}
    {!!data?.queue.length && <select className={control+" w-full"} aria-label="Review order" disabled={busy}
      value={current?.id??""} onChange={e=>{select(e.target.value);note("");report("")}}>
      <option value="">Choose an escalated order</option>
      {data.queue.map(o=><option value={o.id} key={o.id}>{o.number} · ₹{(o.amount/100).toFixed(2)} · {o.retries} retries · {o.evidence??"Awaiting check"}</option>)}
    </select>}
    {current && <div className="space-y-3">
      <button className="text-amber-300 underline" onClick={()=>inspect(current.id)}>Audit &amp; Fusion · {current.number}</button>
      <p className="text-xs text-neutral-400">Enter a reason and re-verify the payment. Approval requires a capture. Rejection requires a verified failure. Retry asks TAEF to resolve the order using fresh evidence.</p>
      <textarea aria-label="Operator remarks" maxLength={500} disabled={busy} className={control+" w-full"} placeholder="Reason for this action" value={remarks} onChange={e=>note(e.target.value)}/>
      <div className="flex flex-wrap gap-2">{(Object.keys(actions) as (keyof typeof actions)[]).map(a=>
        <button key={a} onClick={()=>act(a)} disabled={busy||offline||!remarks.trim()||
          (a==="APPROVE" && current.evidence!=="CAPTURED")||(a==="REJECT" && current.evidence!=="FAILED")}
          className={control+" disabled:opacity-40 hover:border-amber-400 "+(a==="APPROVE"?"text-emerald-300":a==="REJECT"?"text-rose-300":"text-white")}>{actions[a]}</button>)}</div>
    </div>}
    <p role="status" className="text-sm text-teal-300">{busy?"Checking order…":message}</p>
    <details><summary className="cursor-pointer text-neutral-300">Recent operator actions ({data?.history.length??0})</summary>
      <div className="max-h-64 overflow-auto">{data?.history.map(h=><article key={h.request_id} className="border-b border-neutral-800 py-3 text-xs space-y-1">
        <button className="text-amber-300" onClick={()=>inspect(h.transaction_id)}>{h.number} · {h.state}</button>
        <p>{new Date(h.created_at).toLocaleString()} · {h.operator_name} · {h.action} · {h.evidence} · {h.result}</p>
        <p className="break-words text-neutral-300">{h.remarks}</p>
      </article>)}</div>
    </details>
  </section>
}
