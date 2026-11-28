// Explicit opt-in, deterministic local model simulator. No database or outgoing network access.
import http from 'node:http'
const port=Number(process.env.PULSEPASS_STUB_PORT || 18081)
if(!Number.isInteger(port)||port<1024||port>65535)throw new Error('Invalid local port')
http.createServer((req,res)=>{
 if(req.method!=='POST'||req.url!=='/v1/chat/completions'){res.writeHead(404).end();return}
 let data='';req.setEncoding('utf8');req.on('data',chunk=>{data+=chunk;if(data.length>65536)req.destroy()});req.on('end',()=>{try{
  const body=JSON.parse(data), messages=body.messages||[], tool=messages.find(m=>m.role==='tool'),question=messages.find(m=>m.role==='user')?.content||'';let message,finish='stop'
  if(body.tools&&!tool){finish='tool_calls';message={role:'assistant',content:null,tool_calls:[{id:'local-call-1',type:'function',function:{name:'get_order_statistics',arguments:JSON.stringify({from:'2040-01-01T16:00:00Z',to:'2040-01-01T17:00:00Z'})}}]}}
  else if(body.tools){message={role:'assistant',content:'Ready for final response.'}}
  else {message={role:'assistant',content:JSON.stringify({summary:'本地模拟：请结合本次只读订单观察判断。',findings:[{evidenceId:'E01',field:'currentStatusCounts.CONFIRMED',operator:'EQ',value:question.toLowerCase().includes('incorrect')?9:1}],hypotheses:[],recommendations:[],limitations:['本次结果由本地模型模拟器生成。']})}}
  res.writeHead(200,{'content-type':'application/json'});res.end(JSON.stringify({model:'local-stub',choices:[{finish_reason:finish,message}],usage:{prompt_tokens:10,completion_tokens:5,total_tokens:15}}))
 }catch{res.writeHead(400).end()}})
}).listen(port,'127.0.0.1',()=>console.log(`Local deterministic stub listening on 127.0.0.1:${port}`))
