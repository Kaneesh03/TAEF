import ReviewQueue from "./ReviewQueue";
import {useEffect,useState} from "react";
import {getStoredSessionToken} from "./api";

const choices:Record<string,string>={
  success:"Normal checkout",timeout_after_commit:"Timeout after payment",
  declined:"Payment declined",abandoned:"Abandoned checkout",
  participant_unavailable:"Payment service unavailable",delayed_confirmation:"Delayed payment confirmation",
  conflicting_evidence:"Conflicting evidence",manual_review:"Manual verification",duplicate_notification:"Duplicate notification"
};
const directions:Record<string,string>={
  success:"Complete a successful test payment. Check for one confirmed order.",
  declined:"Choose a failed test payment in Razorpay. Verified failure releases stock.",
  abandoned:"Close Razorpay before paying. After about 30 seconds plus retries, expect manual review.",
  timeout_after_commit:"Pay successfully. Nexa ignores the callback and recovers through polling.",
  participant_unavailable:"Pay successfully. The first payment evidence request returns HTTP 503. Watch TAEF retry.",
  delayed_confirmation:"Pay successfully. The first two evidence checks return unknown before confirmation.",
  conflicting_evidence:"Pay successfully. Inventory reports failure against a verified payment. Inspect the conflict in Audit & Fusion.",
  manual_review:"Pay successfully. Payment evidence stays unavailable until TAEF escalates for review.",
  duplicate_notification:"Pay successfully. Nexa processes the verified signal twice. Check for one ledger charge."
};
const guided=["success","declined","abandoned"];
const simulator=["success","timeout_after_commit","declined","participant_unavailable","manual_review"];
type Feed={razor:boolean;appId:string;shop:string;enabled:boolean;expires?:string;scenario:string|null;
  orders:{id:string;number:string;method:string;amount:number;currency:string;stock:string;attempts:number;charges:number|null;duration:number;replays:number;observation:string;notifications:number;reads:number;status:string;scenario:string;exercise:boolean}[]};

export default function NexaControls({operator,appId,inspect,refresh}:{operator:boolean;appId:string;inspect:(id:string)=>void;refresh:boolean}){
  const [feed,setFeed]=useState<Feed>();
  const [error,setError]=useState("");
  const [busy,setBusy]=useState(false);
  const [revision,update]=useState(0);
  const headers={Authorization:"Bearer "+getStoredSessionToken()};
  useEffect(()=>{
    if(busy)return;
    const controller=new AbortController();
    let timer:number;
    async function read(){
      let delay=1500;
      try{
        const res=await fetch("/api/live",{headers,signal:controller.signal,cache:"no-store"});
        if(!res.ok||!res.headers.get("content-type")?.includes("json"))throw Error();
        const data:Feed=await res.json();
        if(controller.signal.aborted)return;
        setFeed(data);
        if(!refresh){
          if(!data.enabled||!data.expires)return;
          delay=Math.max(2000,Date.parse(data.expires)-Date.now()+500);
        }
      }catch{
        if(controller.signal.aborted)return;
        setError("Connection interrupted. Check lab status before checkout.");
        delay=5000;
      }
      timer=window.setTimeout(read,delay);
    }
    read();
    return ()=>{controller.abort();clearTimeout(timer)};
  },[appId,refresh,revision,busy]);
  async function change(command:{enabled:boolean}|{scenario:string}){
    setBusy(true);
    setError("");
    try{
      const result=await fetch("/api/live",{method:"POST",headers:{...headers,"Content-Type":"application/json"},body:JSON.stringify(command)});
      if(!result.ok)throw Error();
      const state=await result.json();
      setFeed(old=>old&&{...old,...state});
    }catch{setError("Could not confirm the change. Check lab status before checkout.")}
    finally{setBusy(false);update(v=>v+1)}
  }
  if(!feed||feed.appId!==appId)return null;
  const latest=feed.orders[0];
  const uncertain=feed.orders.filter(o=>["TIMEOUT","UNKNOWN"].includes(o.observation));
  const recovered=uncertain.filter(o=>o.status==="COMPLETED");
  const armed=feed.enabled?feed.scenario:null;
  const exercise=latest && (latest.exercise||latest.scenario!=="success");
  return <section id="lab" className="nexa24 space-y-3 text-sm">
    <div className="grid gap-4 lg:grid-cols-2">
      <div className="bg-neutral-900 border border-neutral-800 rounded-xl p-5 space-y-3">
        <div className="flex flex-wrap items-center gap-3">
          <h2 className="font-semibold text-base">Live monitoring</h2>
          <span className="text-xs text-teal-300">● Automatic</span>
          <a className="ml-auto text-amber-400" href={feed.shop} target="_blank" rel="noreferrer">Open Nexa ↗</a>
        </div>
        <p className="text-neutral-400">Nexa · {feed.razor?"Razorpay Test Mode":"Local simulator"}</p>
        {latest ? <>
          <p className="text-xs text-neutral-300">Latest order · {exercise?"Lab · "+choices[latest.scenario]:"Standard checkout"} · {latest.method?.toUpperCase()} {latest.currency} {(latest.amount/100).toFixed(2)}</p>
          <button onClick={()=>inspect(latest.id)} className="text-left text-amber-300 hover:underline">{latest.number} · {latest.status} · Audit &amp; Fusion ↗</button>
          <p className="text-xs text-neutral-300">Stock {latest.stock} · Attempts {latest.attempts} · Ledger charges {latest.charges??"unconfirmed"} · Checkout replays {latest.replays}{latest.notifications>0 && <> · Notification replays {latest.notifications}</>}{latest.reads>0 && <> · Payment checks {latest.reads}</>} · Created to last update {latest.duration.toFixed(2)} s</p>
          <p className="text-xs text-neutral-400">Last {feed.orders.length} orders · {uncertain.length} with timeout or unknown status · {recovered.length} of those completed (including manual review) · {feed.orders.reduce((n,o)=>n+o.replays,0)} checkout replays handled</p>
        </> : <p>Place an order in Nexa. Open Audit &amp; Fusion on any transaction to see its timeline, participant evidence and decision thresholds.</p>}
      </div>
      <aside className={"rounded-xl border p-5 space-y-3 "+(feed.enabled?"border-amber-500/60 bg-amber-950/20":"border-neutral-800 bg-neutral-900")}>
        <div className="flex flex-wrap gap-3 items-center justify-between">
          <h2 className="font-semibold text-base">Fault Injection Lab</h2>
          <button type="button" role="switch" aria-label="Fault Injection Lab" aria-checked={feed.enabled} disabled={busy}
            onClick={()=>change({enabled:!feed.enabled})}
            className="flex items-center gap-2 text-xs font-semibold rounded-full px-2 py-1 focus-visible:outline-amber-400 disabled:opacity-60">
            {feed.enabled?"ON":"OFF"}
            <span className={"w-10 h-6 rounded-full p-1 "+(feed.enabled?"bg-amber-400":"bg-neutral-600")}>
              <span className={"block h-4 w-4 rounded-full motion-safe:transition-transform "+(feed.enabled?"translate-x-4 bg-black":"bg-white")}/>
            </span>
          </button>
        </div>
        {feed.enabled ? <>
          <select disabled={busy} aria-label="Next checkout" className="bg-neutral-950 border border-neutral-700 rounded-lg px-3 py-2 w-full" value={armed??""} onChange={e=>change({scenario:e.target.value})}>
            <option value="" disabled>Choose an exercise</option>
            {Object.entries(choices).filter(([id])=>feed.razor||simulator.includes(id)).map(([id,name])=><option key={id} value={id}>{name}</option>)}
          </select>
          {armed && <p>{feed.razor?directions[armed]:choices[armed]} </p>}
          <p role="status" className="text-amber-300 text-xs">{armed?(feed.razor&&guided.includes(armed)?"Guided checkout":"Simulated fault")+" · Next new order in this browser only":"No exercise selected · Checkout runs normally"}</p>
          <p className="text-xs text-neutral-400">Turns off after 10 minutes. Switching off cancels unused selections. Orders in progress keep their original settings.</p>
        </> : <p className="text-neutral-300">Checkout runs automatically. Switch on the lab to demonstrate one of {feed.razor?"nine":"five"} exercises in this browser.</p>}
        {busy && <p role="status">Saving…</p>}
        {error && <p role="alert" className="text-rose-300">{error} <button className="underline" onClick={()=>{setError("");update(v=>v+1)}}>Recheck</button></p>}
      </aside>
    </div>
    <div id="review">{feed.razor && (operator ? <ReviewQueue key={appId} inspect={inspect} refresh={refresh}/> :
      <p className="text-xs text-neutral-400">Sign in with the operator credential to resolve escalated orders.</p>)}</div>
  </section>
}
