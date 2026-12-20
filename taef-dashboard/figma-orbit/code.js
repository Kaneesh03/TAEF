async function create(){
 const fontName={family:'Inter',style:'Regular'};
 await figma.loadFontAsync(fontName);
 const ink='F6F6FF',dim='ACB3CE',accent='B6A4FF',mint='51DFB4';
 function paint(hex){const [r,g,b]=hex.match(/../g).map(x=>parseInt(x,16)/255);return [{type:'SOLID',color:{r,g,b}}]}
 function box(parent,name,x,y,w,h,c,r=16){
  const n=figma.createFrame();if(parent)parent.appendChild(n);
  n.name=name;n.resize(w,h);n.x=x;n.y=y;n.fills=paint(c);n.cornerRadius=r;return n
 }
 function label(p,s,x,y,size=15,c=ink){
  const t=figma.createText();p.appendChild(t);t.fontName=fontName;t.fontSize=size;t.characters=s;t.x=x;t.y=y;t.fills=paint(c)
 }
 const root=box(null,'TAEF / Recovery overview / Sample data',figma.viewport.center.x-720,figma.viewport.center.y-490,1440,980,'080911',0);
 const nav=box(root,'Navigation',0,0,218,980,'10101F',0);
 label(nav,'◈  TAEF',26,26,26,accent);
 box(nav,'Active',12,111,192,46,'312850');
 ['Overview','Transactions','Analytics','Participants','Fault Injection Lab','Manual review'].forEach((v,i)=>label(nav,v,30,124+i*54,15,i?dim:ink));
 const top=box(root,'Session',218,0,1222,66,'10101F',0);
 label(top,'Nexa    /    Recovery console',38,23);label(top,'●   Auto   2s      ↻   Refresh',978,23,14,mint);
 label(root,'DISTRIBUTED TRANSACTIONS',256,94,12,accent);label(root,'Recovery overview',256,116,36);
 label(box(root,'Transactions link',1214,107,184,42,accent,10),'View transactions  ↗',19,12,14,'181132');
 const names=['Transactions','Completed','In doubt','Compensated','Escalated','Running'];
 names.forEach((s,i)=>{
 const p=box(root,s,256+i*192,183,182,114,'191B2D');
 label(p,s,16,15,14,dim);label(p,String([14,11,0,3,0,0][i]),16,42,31);
 box(p,'Track',16,95,150,3,'303247',1);
 if([0,1,3].includes(i))box(p,'Share',16,95,[150,118,0,32][i],3,i===0?ink:i===1?mint:'FFC56E',1)
 });
 label(root,'▸   Transaction state distribution   ·   14 total',256,312,13,dim);
 const flow=box(root,'Transaction flow',256,352,710,380,'17182C');
 label(flow,'Transaction flow',24,22,20);label(flow,'▷   Replay',598,26,15,accent);label(flow,'NXA-024   /   1 retry',24,62,13,dim);
 ['Payment','Inventory','Order'].forEach((s,i)=>{
 const y=103+i*74;
 const wire=figma.createVector();flow.appendChild(wire);wire.vectorPaths=[{windingRule:'NONE',data:'M 0 '+(i*74)+' C 92 '+(i*74)+' 92 74 177 74'}];wire.x=215;wire.y=133+Math.min(i*74,74);wire.strokes=paint(mint);wire.dashPattern=[5,5];
 const n=box(flow,s,24,y,191,60,'1B2934',10);label(n,s,14,10);label(n,'Success',14,33,12,mint);label(n,i?'96.5%':'98.3%',128,21,13,mint)
 });
 box(flow,'Decision path',442,207,109,2,mint,0);
 for(let i=0;i<3;i++)box(flow,'Ledger layer',330,211-i*10,124,55,['403184','6451BB','8970FF'][i],26);
 const hub=box(flow,'Fusion hub',342,157,100,100,'433080',50);label(hub,'TAEF',25,26,20);label(hub,'Fusion',30,54,13);
 label(box(flow,'Outcome',548,165,140,84,'183033'),'Completed',26,32,16,mint);
 label(flow,'Participant trust at capture',24,341,13,dim);label(flow,'Audit & Fusion  ↗',550,340,14,accent);
 const audit=box(root,'Evidence fusion',984,352,414,380,'151727');label(audit,'Evidence fusion',24,22,20);
 label(audit,'99.9%',24,80,40,accent);label(audit,'Verify success',190,82,19);label(audit,'Threshold   85%',190,112,14,dim);
 ['Source             Age          Trust          Weight','Payment          6.4s          98.3%        92.1%','Inventory        6.4s          96.5%        90.5%','Order               6.4s          96.5%        90.5%'].forEach((s,i)=>label(audit,s,24,168+i*38,15,i?ink:dim));
 label(audit,'How was this calculated?',24,340,14,accent);
 ['Live monitoring','Fault Injection Lab'].forEach((s,i)=>{const p=box(root,s,256+i*581,754,561,188,'151727');label(p,s,24,23,20);label(p,i?'○   Off':'●   Automatic',410,25,15,i?dim:mint);label(p,i?'Enable to select one of nine exercises.':'Nexa   /   Razorpay Test Mode',24,80,16,dim)});
 figma.currentPage.selection=[root];figma.viewport.scrollAndZoomIntoView([root]);
}
create().then(()=>figma.closePlugin()).catch(e=>figma.closePlugin(String(e)))
