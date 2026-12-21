---
name: wide-research
description: Bahut saare alag items par ek jaisi research: har item ka same structure me result table
---
# Wide Research
Jab user ek hi sawal 10-200 alag cheezon par chahe (companies, products, log, shehar, college) aur result ek table me.

## Steps
1. Input list saaf karo: duplicate hatao, naam ek jaise likho. Ginti user ko batao.
2. Output ke fields pehle tay karo (kam se kam, saaf: naam, field 1..n, source link). Free-form field tabhi jab user ne manga ho.
3. `task_plan` banao (goal + batch steps), phir `task_run` se background me chalao; sawaal chhota ho to khud kar lo. User ko turant bolo "research shuru ho gayi".
4. Har item ke liye alag `web_search` + `web_fetch`; items ek dusre par nirbhar na ho tabhi saath. 1 par test, phir 10, phir baaki chhote batch me.
5. Result me har item: mila / nahi mila (kyun). Jo source se pakka nahi hua use khaali rakho, andaza mat likho.
6. Aakhir me ginti batao: total, safal, fail. Table `create_document` (csv/xlsx) me do aur `deliver_file` se bhejo. Progress ke liye `task_status`.

## Mat karna
- Ek item ka result doosre me mat milao.
- Rate limit ya block aaye to ruk jao, baaki kal ya thodi der baad.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
