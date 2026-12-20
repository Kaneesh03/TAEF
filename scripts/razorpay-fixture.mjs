// Offline contract check only. No gateway credentials or internet required.
import {createServer} from 'node:http';
import {createHmac,randomUUID} from 'node:crypto';
import {once} from 'node:events';
import assert from 'node:assert/strict';

const orders=new Map();
export function recordLateDecline(receipt){
  const order=Array.from(orders.values()).find(o=>o.receipt===receipt);
  assert(order && !order.payment);
  order.payment={id:'pay_'+randomUUID().replaceAll('-',''),order_id:order.id,method:'upi',currency:'INR',
    amount:order.amount,captured:false,status:'failed',amount_refunded:0};
}
export async function startFixture(){
  const server=createServer(async(req,res)=>{
    res.setHeader('Content-Type','application/json');
    if(req.headers.authorization!=='Basic '+Buffer.from('rzp_test_fixture:fixture').toString('base64')){
      res.writeHead(401);return res.end('{}');
    }
    if(req.method==='POST'&&req.url==='/v1/orders'){
      let raw='';
      for await (const chunk of req)raw+=chunk;
      const order={...JSON.parse(raw),id:'order_'+randomUUID().replaceAll('-',''),status:'created'};
      orders.set(order.id,order);
      return res.end(JSON.stringify(order));
    }
    const order=orders.get(req.url.split('/')[3]);
    if(order && !req.url.endsWith('/payments'))return res.end(JSON.stringify({...order,status:'attempted',amount_paid:0,attempts:1}));
    res.end(JSON.stringify({items:order?.payment?[order.payment]:[]}));
  }).listen(0,'127.0.0.1');
  await once(server,'listening');
  server.unref();
  return {RAZORPAY_KEY_ID:'rzp_test_fixture',RAZORPAY_KEY_SECRET:'fixture',RAZORPAY_WEBHOOK_SECRET:'hook',NEXA_CONTRACT_PORT:String(server.address().port)};
}
export async function verifyGateway(shop,order,scenario,webhookOnly){
  assert.equal(order.status,'PROCESSING');
  assert.equal(order.currency,'INR');
  const record=orders.get(order.gateway.order_id);
  assert.equal(record.receipt,order.orderNumber);
  assert.equal(record.amount,order.totalCents);
  const sign=(data,secret)=>createHmac('sha256',secret).update(data).digest('hex');
  const payment={id:'pay_'+randomUUID().replaceAll('-',''),order_id:record.id,method:'upi',currency:'INR',amount:record.amount,captured:true,status:'captured',amount_refunded:0};
  if(['declined','abandoned','late_capture'].includes(scenario)){
    if(scenario==='declined')record.payment={...payment,status:'failed',captured:false};
    const result=await fetch(shop+'/api/razorpay/confirm',{method:'POST',body:JSON.stringify({orderNumber:order.orderNumber,accessToken:order.accessToken,dismissed:true})});
    assert.equal(result.status,200);
    console.log('Testing',scenario);
    if(scenario==='late_capture'){
      const url=shop+'/api/orders/'+order.orderNumber+'?token='+order.accessToken;
      for(let i=0;i<200;i++){
        if((await (await fetch(url)).json()).order.status==='RECOVERY_PENDING'){
          record.payment=payment;
          return;
        }
        await new Promise(resolve=>setTimeout(resolve,250));
      }
      assert.fail('Expected handoff to TAEF before late capture');
    }
    return;
  }
  const reply={razorpay_order_id:record.id,razorpay_payment_id:payment.id,razorpay_signature:'0'.repeat(64)};
  const post=async()=>fetch(shop+'/api/razorpay/confirm',{method:'POST',body:JSON.stringify({orderNumber:order.orderNumber,accessToken:order.accessToken,reply})});
  assert.equal((await post()).status,403);
  reply.razorpay_signature=sign(record.id+'|'+payment.id,'fixture');
  record.payment={...payment,amount:payment.amount+1};
  assert.equal((await post()).status,200);
  const read=async()=> (await (await fetch(shop+'/api/orders/'+order.orderNumber+'?token='+order.accessToken)).json()).order;
  assert.equal((await read()).status,'PROCESSING');
  record.payment=payment;
  if(scenario==='lost_callback')return; // Gateway captured, neither notification reached Nexa.
  const raw=JSON.stringify({event:'payment.captured',payload:{payment:{entity:payment}}});
  const hook=async sig=>fetch(shop+'/api/razorpay/webhook',{method:'POST',headers:{'x-razorpay-signature':sig},body:raw});
  assert.equal((await hook(sign(raw+' ','hook'))).status,403);
  if(!webhookOnly) assert.equal((await post()).status,200);
  const signature=sign(raw,'hook');
  assert.equal((await hook(signature)).status,204);
  assert.equal((await hook(signature)).status,204);
  console.log('Verified test order, signature rejection, amount mismatch and repeated webhook');
}
