// All IDs come from this run's database manifest. per-vu-iterations supplies a
// globally unique (VU, iteration) pair; duplicates are an explicit scenario.
import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import exec from 'k6/execution';
const data=JSON.parse(open(__ENV.DATA_FILE || './data.json'));
const vus=Number(__ENV.VUS || 1), iterations=Number(__ENV.ITERATIONS || 1);
const mode=__ENV.MODE || 'smoke';
if (!['smoke','load','contention','duplicate'].includes(mode) || vus<1 || iterations<1) throw new Error('invalid configuration');
if (mode!=='duplicate' && data.users.length < vus*iterations) throw new Error('insufficient unique users');
const counts={};
for (const name of ['success','sold_out','duplicate','other_business','http_5xx','network_error','timeout','unexpected']) counts[name]=new Counter('purchase_'+name);
const bad=new Rate('purchase_bad_rate'), successTime=new Trend('purchase_success_duration',true), soldTime=new Trend('purchase_sold_out_duration',true);
export const options={scenarios:{purchase:{executor:'per-vu-iterations',vus,iterations,maxDuration:'3m'}},summaryTrendStats:['avg','med','p(95)','p(99)','max'],thresholds:{purchase_bad_rate:['rate==0'],checks:['rate==1']}};
export default function () {
 const index=(exec.vu.idInTest-1)*iterations+exec.vu.iterationInScenario;
 const user=data.users[mode==='duplicate'?0:index];
 const response=http.post(__ENV.BASE_URL+'/api/v1/purchases',JSON.stringify({userId:user,ticketTypeId:data.ticket}),{headers:{'Content-Type':'application/json'},timeout:'30s',responseCallback:http.expectedStatuses(201,409)});
 let body; try { body=JSON.parse(response.body); } catch (_) { body=null; }
 let kind;
 if (response.error_code===1050) kind='timeout';
 else if(response.status===0) kind='network_error';
 else if(response.status>=500) kind='http_5xx';
 else if(response.status===201 && body && body.status==='CONFIRMED' && body.userId===user && body.ticketTypeId===data.ticket && Number.isInteger(body.orderId) && body.orderId>0 && body.activityId===data.activity && body.createdAt && body.priceSnapshot!==undefined) kind='success';
 else if(response.status===409 && body && body.error==='Sold out') kind='sold_out';
 else if(response.status===409 && body && body.error==='Active order already exists') kind='duplicate';
 else if(response.status>=400 && response.status<500 && body && typeof body.error==='string') kind='other_business';
 else kind='unexpected';
 counts[kind].add(1);
 const expected=kind==='success' || (mode==='contention' && kind==='sold_out') || (mode==='duplicate' && kind==='duplicate');
 bad.add(!expected);
 check(response,{'valid expected business response':()=>expected,'JSON parsed':()=>body!==null,'success fields valid':()=>response.status!==201 || kind==='success'});
 if(kind==='success') successTime.add(response.timings.duration);
 if(kind==='sold_out') soldTime.add(response.timings.duration);
}
export function handleSummary(data) { return {'/results/summary.json':JSON.stringify(data,null,2),stdout:JSON.stringify(data,null,2)}; }
