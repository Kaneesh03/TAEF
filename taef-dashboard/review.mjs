// Local Phase 22 integration only. Both schemas share a database, so handoff
// to the normal recovery worker and the Nexa order change commit together.
const uuid=/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;
const actions=['VERIFY','RETRY','APPROVE','REJECT','HOLD'];
export async function review(req,res,{pool,shop,appId,me}){
  function reply(code,data){res.statusCode=code;res.end(JSON.stringify(data))}
  if(me.role!=='OPERATOR')return reply(403,{error:'Operator login required'});
  if(req.method==='GET'){
    const queue=await pool.query(`SELECT t.transaction_id id,t.order_id number,o.total_cents amount,t.retry_count retries,
        t.updated_at since, r.evidence,r.result
      FROM taef22.transactions t JOIN nexa22.transactions m ON m.taef_transaction_id=t.transaction_id::text
      JOIN nexa22.orders o ON o.id=m.order_id AND o.order_number=t.order_id
      LEFT JOIN LATERAL (SELECT evidence,result FROM taef22.operator_reviews
        WHERE transaction_id=t.transaction_id ORDER BY created_at DESC LIMIT 1) r ON true
      WHERE t.app_id=$1 AND t.current_state='MANUAL_ESCALATION' AND o.status='MANUAL_REVIEW'
        AND o.currency='INR' AND m.provider='taef' ORDER BY t.updated_at`,[appId]);
    const history=await pool.query(`SELECT r.*,t.order_id number,t.current_state state FROM taef22.operator_reviews r
      JOIN taef22.transactions t USING(transaction_id) WHERE t.app_id=$1 ORDER BY r.created_at DESC LIMIT 100`,[appId]);
    return reply(200,{queue:queue.rows,history:history.rows});
  }
  if(req.method!=='POST')return reply(405,{});
  let body='';
  for await(const chunk of req){body+=chunk;if(body.length>4096)return reply(413,{})}
  let input;
  try{input=JSON.parse(body)}catch{return reply(400,{})}
  const {id,requestId,action,remarks}=input??{};
  if(!uuid.test(id)||!uuid.test(requestId)||!actions.includes(action)||typeof remarks!=='string'||
    !remarks.trim()||remarks.length>500||remarks.includes('\0'))return reply(400,{error:'Select a case and enter a reason.'});
  const client=await pool.connect();
  try{
    await client.query('BEGIN');
    const finish=async(code,data)=>{await client.query('COMMIT');reply(code,data)};
    const query=(sql,args)=>client.query(sql,args);
    const cases=await query(`SELECT t.current_state,t.retry_count,o.id,o.status,o.total_cents,a.id attempt,
      a.raw_response->>'gatewayOrder' gateway,a.raw_response->>'operationId' operation,
      EXISTS(SELECT 1 FROM taef22.recovery_jobs j WHERE j.transaction_id=t.transaction_id) delivery
      FROM taef22.transactions t JOIN nexa22.transactions m ON m.taef_transaction_id=t.transaction_id::text
      JOIN nexa22.orders o ON o.id=m.order_id AND o.order_number=t.order_id
      JOIN nexa22.payment_attempts a ON a.order_id=o.id AND a.amount_cents=o.total_cents
      WHERE t.app_id=$1 AND t.transaction_id=$2 AND m.provider='taef' AND o.currency='INR'
      FOR UPDATE OF t,o,a`,[appId,id]);
    const row=cases.rows[0];
    if(cases.rowCount!==1)return await finish(404,{error:'No unique matching order'});
    const prior=await query('SELECT * FROM taef22.operator_reviews WHERE request_id=$1',[requestId]);
    if(prior.rowCount){
      const p=prior.rows[0];
      if(p.transaction_id!==id || p.action!==action || p.remarks!==remarks.trim())return await finish(409,{error:'Request ID reused'});
      return await finish(200,{result:p.result,evidence:p.evidence,replayed:true});
    }
    if(row.current_state!=='MANUAL_ESCALATION'||row.status!=='MANUAL_REVIEW')
      return await finish(409,{error:'Case already processed. Refresh the queue.'});
    let evidence='UNCHECKED',payment;
    if(action!=='HOLD'){
      try{
        const response=await fetch(shop+'/api/razorpay/evidence/'+id,{redirect:'error',
          headers:{'x-taef-review':process.env.TAEF_REVIEW_SECRET},signal:AbortSignal.timeout(12000)});
        if(!response.ok)throw Error();
        const proof=await response.json();
        payment=proof.payment;
        evidence=proof.gateway===row.gateway && proof.amount===row.total_cents &&
          /^pay_[a-zA-Z0-9]+$/.test(payment?.id) && (!row.operation||row.operation===payment.id) &&
          typeof payment.failed==='boolean' ? (payment.failed?'FAILED':'CAPTURED'):'UNKNOWN';
      }catch{evidence='UNAVAILABLE'}
    }
    let result=action==='HOLD'?'HELD':action==='VERIFY'?'CHECKED':'BLOCKED';
    const allowed=(evidence==='CAPTURED' && ['APPROVE','RETRY'].includes(action)) ||
      (evidence==='FAILED' && ['REJECT','RETRY'].includes(action));
    if(allowed && !row.delivery){
      const stock=await query(`SELECT product_id,quantity,status FROM inventory_reservations WHERE order_id=$1
        ORDER BY product_id FOR UPDATE`,[row.id]);
      const items=await query('SELECT product_id,quantity FROM order_items WHERE order_id=$1 ORDER BY product_id',[row.id]);
      const ledger=await query('SELECT 1 FROM payment_ledger WHERE order_id=$1 OR operation_id=$2',[row.id,payment.id]);
      const matches=items.rowCount>0 && items.rowCount===stock.rowCount && items.rows.every((item,i)=>
        item.product_id===stock.rows[i].product_id && item.quantity===stock.rows[i].quantity &&
        stock.rows[i].status==='RESERVED');
      if(matches && !ledger.rowCount){
        if(payment.failed){
          await query(`WITH released AS (UPDATE inventory_reservations SET status='RELEASED',updated_at=now()
            WHERE order_id=$1 AND status='RESERVED' RETURNING product_id,quantity)
            UPDATE products p SET stock=p.stock+r.quantity,updated_at=now() FROM
            (SELECT product_id,sum(quantity) quantity FROM released GROUP BY product_id) r WHERE p.id=r.product_id`,[row.id]);
        }
        await query(`UPDATE payment_attempts SET status=$2,responded_at=now(),
          raw_response=raw_response || $3::jsonb WHERE id=$1`,[row.attempt,payment.failed?'DECLINED':'SUCCEEDED',
          JSON.stringify({operationId:payment.id,paymentMethod:payment.method,source:'review'})]);
        await query("UPDATE orders SET status='RECOVERY_PENDING',payment_status=$2,updated_at=now() WHERE id=$1",
          [row.id,payment.failed?'DECLINED':'UNKNOWN']);
        await query(`UPDATE taef22.transactions SET current_state='IN_DOUBT',retry_count=0,next_retry_at=TIMESTAMP 'epoch',
          evidence_batch=NULL,updated_at=now() WHERE transaction_id=$1`,[id]);
        await query(`INSERT INTO taef22.transaction_events(transaction_id,from_state,to_state,reason)
          VALUES($1,'MANUAL_ESCALATION','IN_DOUBT',$2)`,[id,'Operator '+action+' · '+evidence+' · '+remarks.trim().slice(0,160)]);
        result='QUEUED';
      }else result='CHECK_STOCK_OR_LEDGER';
    }else if(allowed)result='CHECK_PREVIOUS_DELIVERY';
    await query(`INSERT INTO taef22.operator_reviews(request_id,transaction_id,operator_name,action,remarks,evidence,result,previous_retries)
      VALUES($1,$2,$3,$4,$5,$6,$7,$8)`,[requestId,id,me.principal,action,remarks.trim(),evidence,result,row.retry_count]);
    return await finish(200,{result,evidence});
  }catch(error){await client.query('ROLLBACK');console.error('Review failed',error.code);throw error}
  finally{client.release()}
}
