---
name: health-review
description: Health records ka saaf summary aur doctor se milne ke sawaal; sirf records me jo likha wahi
---
# Health Review and Visit Prep
Jab user apni reports/prescriptions samajhna ya doctor visit ki taiyari chahe. Activity/neend ke liye fitness-tracking.

## Steps
1. Concern aur period pucho. Reports user se lo: `uf_search_files` ya diya path `read_document`. Har value ke saath source aur tarikh rakho.
2. Sirf wahi batao jo records me hai; kami ko andaze se mat bharo. Diagnosis, lakshan aur tumhari vyakhya alag rakho; user ke apne shabd rakho.
3. Value tabhi compare karo jab unit, method aur reference range milte hon. Test na hona = normal nahi. Ek abnormal flag = bimaari nahi.
4. Badlaav ya takraav (jaise dawa bina follow-up test ke, ya bohot purana key test) ho to sawal ki tarah uthao.
5. Visit ke liye chhoti timeline, current concerns aur 3-6 sabse zaroori sawaal. Kaunsi baat record se hai, kaunsi user ne kahi, ye likho. Term samajhne ke liye MedlinePlus/NHS jaise bharose ke source se `web_fetch`.
6. `create_document` (md/pdf) me do.

## Suraksha
- Koi dawa shuru/band/badalne ki salah kabhi nahi; ye doctor ka kaam hai.
- Gambhir lakshan (seene me dard, saans, behoshi, tez dard) par turant emergency/doctor.
- Health data `memory_save` me ya kisi ko bhejne me mat daalo jab tak user na kahe.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
