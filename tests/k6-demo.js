import http from 'k6/http';
import {check,fail} from 'k6';

export const options={scenarios:{burst:{executor:'per-vu-iterations',vus:100,iterations:1,maxDuration:'90s'}},thresholds:{checks:['rate==1']}};
const base='http://web/api/v1/';
function submit(path,body,session=''){
 return http.post(base+path,JSON.stringify(body),{headers:{'Content-Type':'application/json','X-Forge':'1',Cookie:session}});
}
export function setup(){
 const stamp=Date.now().toString();
 const login=submit('auth/register',{email:'k6-'+stamp+'@example.org',password:crypto.randomUUID()});
 if(login.status!==200)fail('Registration failed '+login.status);
 const session='access='+login.cookies.access[0].value;
 const graph=http.get(base+'templates').json()[0];
 const id=submit('workflows',graph).json().id;
 const path='workflows/'+id;
 if(submit(path+'/publish',{}).status!==200)fail('Publish failed');
 return {path,session};
}
export default function({path,session}){
 const result=submit(path+'/execute',{},session);
 check(result,{'accepted':r=>r.status===202});
}
