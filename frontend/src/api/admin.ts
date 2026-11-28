import { jsonBody, request } from './http'
export type ToolName='get_system_health'|'get_purchase_metrics'|'get_database_pool_metrics'|'get_order_statistics'|'get_operational_diagnostics'
export interface ToolResult { tool:string; status:string; source:string; scope:string; observedAt:string; data:Record<string,unknown>|null; limitations:string[]; errorCode:string|null }
export interface Finding { evidenceId:string; field:string; operator:string; status:string; actualValue:string|null; renderedFact:string|null }
export interface Evidence { evidenceId:string; tool:string; status:string; observedAt:string; observation:{status:string;scope?:string;data?:Record<string,unknown>} }
export interface AgentResult {runId:string;status:string;stopReason:string;groundingStatus:string|null;generatedSummary:string|null;summaryVerified:boolean;verifiedFindings:Finding[];rejectedFindingCount:number|null;hypotheses:{description:string;evidenceIds:string[];verified:boolean}[];recommendations:{description:string;evidenceIds:string[];executable:boolean}[];evidence:Evidence[];modelCalls:number;toolCalls:number;usage:{inputTokens:number|null;outputTokens:number|null;totalTokens:number|null;complete:boolean};elapsedMillis:number;limitations:string[];errorCode:string|null}
export function execute(tool:ToolName,args:Record<string,string>={}) {return request<ToolResult>('/api/v1/admin/agent/tools/execute',jsonBody({tool,arguments:args}))}
export function ask(question:string) {return request<AgentResult>('/api/admin/agent/query',jsonBody({question}),120000)}
export function display(value:unknown):string {return value===null || value===undefined?'不可用':String(value)}
export function utcWindow(from:string,to:string) { const a=Date.parse(from+'Z'),b=Date.parse(to+'Z');if(!Number.isFinite(a)||!Number.isFinite(b)||b<=a||b-a>86400000)throw new Error('请选择不超过 24 小时的有效 UTC 时间区间。');return {from:new Date(a).toISOString(),to:new Date(b).toISOString()} }
