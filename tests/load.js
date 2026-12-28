import http from 'k6/http';
import {check} from 'k6';
export const options = {scenarios:{burst:{executor:'per-vu-iterations',vus:100,iterations:1,maxDuration:'60s'}},thresholds:{checks:['rate==1']}};
export default function(){
 const response=http.post('http://127.0.0.1:8098/api/v1/workflows/'+__ENV.WORKFLOW+'/execute','{}',{headers:{'Content-Type':'application/json','X-Forge':'1',Cookie:'access='+__ENV.ACCESS}});
 check(response,{'accepted':r=>r.status===202});
}
