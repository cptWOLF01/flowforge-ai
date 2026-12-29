import http from 'k6/http';
import {check} from 'k6';
import {setup as createDemo} from './k6-demo.js';
const lab = __ENV.FORGE_TEST_LAB === '1';
export const options = {scenarios:{burst:{executor:'per-vu-iterations',vus:100,iterations:1,maxDuration:'60s'}},thresholds:{checks:['rate==1']}};
export function setup(){
 if(lab) return createDemo();
 if(!__ENV.WORKFLOW || !__ENV.ACCESS) throw new Error('Provide a local workflow and test session');
 return {path:'workflows/'+__ENV.WORKFLOW, session:'access='+__ENV.ACCESS};
}
export default function({path,session}){
 const base=lab?'http://web/api/v1/':'http://127.0.0.1:8098/api/v1/';
 const response=http.post(base+path+'/execute','{}',{headers:{'Content-Type':'application/json','X-Forge':'1',Cookie:session}});
 check(response,{'accepted':r=>r.status===202});
}
