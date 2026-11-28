import { defineStore } from 'pinia'
import { ref, watch } from 'vue'
import { ApiError } from '../api/http'
import { ask, execute, type AgentResult, type ToolName, type ToolResult } from '../api/admin'
import { useSession } from './session'
export type RunState='IDLE'|'SUBMITTING'|'COMPLETE'|'PARTIAL'|'ERROR'|'BUSY'|'DISABLED'|'FORBIDDEN'|'NETWORK_ERROR'
export function access(user:{role:string}|null):'login'|'forbidden'|'allow' {return !user?'login':user.role==='ADMIN'?'allow':'forbidden'}
export const useAdmin=defineStore('admin',()=>{
 const session=useSession(), epoch=ref(0), panels=ref<Partial<Record<ToolName,ToolResult>>>({}),errors=ref<Partial<Record<ToolName,string>>>({}),result=ref<AgentResult|null>(null),state=ref<RunState>('IDLE'),error=ref('')
 function clear(){epoch.value++;panels.value={};errors.value={};result.value=null;state.value='IDLE';error.value=''}
 watch(()=>[session.generation,session.user?.userId,session.user?.role],clear,{flush:'sync'})
 function valid(ticket:number){return ticket===epoch.value && session.user?.role==='ADMIN'}
 function failure(e:unknown):RunState { if(e instanceof ApiError){if(e.status===401 || e.status===403)return 'FORBIDDEN';if(e.status===429)return 'BUSY';if(e.status===503 && e.code==='AGENT_API_DISABLED')return 'DISABLED';if(e.status===null)return 'NETWORK_ERROR'}return 'ERROR' }
 async function reject(e:unknown,ticket:number){if(!valid(ticket))return;const s=failure(e);if(s==='FORBIDDEN'){clear();state.value='FORBIDDEN';error.value='权限不足或会话已失效，受限数据已清除。';if(e instanceof ApiError && e.status===401){session.user=null}return}error.value=s==='DISABLED'?'Agent API 当前未启用。':s==='BUSY'?'服务繁忙，请稍后手动重试。':s==='NETWORK_ERROR'?'网络或等待超时；这不代表后端任务已取消。':'请求未完成，请稍后重试。';state.value=s}
 async function load(tool:ToolName,args:Record<string,string>={}){const ticket=epoch.value;try{const r=await execute(tool,args);if(valid(ticket)){panels.value[tool]=r;delete errors.value[tool]}}catch(e){if(!valid(ticket))return;if(e instanceof ApiError && (e.status===401||e.status===403)){await reject(e,ticket);return}errors.value[tool]='获取失败';delete panels.value[tool]}}
 async function run(question:string){if(state.value==='SUBMITTING')return;const q=question.trim();if(!q||q.length>2000||new TextEncoder().encode(q).length>8000){error.value='问题不能为空，且须在 2000 字符和 8000 字节以内。';state.value='ERROR';return}const ticket=epoch.value;state.value='SUBMITTING';error.value='';result.value=null;try{const r=await ask(q);if(!valid(ticket))return;result.value={...r,verifiedFindings:(r.verifiedFindings??[]).filter(f=>f.status==='VERIFIED' && r.evidence.some(e=>e.evidenceId===f.evidenceId))};state.value=r.status==='OK' && r.groundingStatus==='COMPLETE_VERIFIED_FINDINGS'?'COMPLETE':r.status==='OK'||r.status==='PARTIAL'?'PARTIAL':'ERROR'}catch(e){await reject(e,ticket)}}
 return {panels,errors,result,state,error,clear,load,run}
})
