---
name: forget
description: User kahe 'ye bhool jao/delete kar do' to saved memory aur uski copies hatana, aur sach batana kya hata
---
# Forget
Jab user kisi khaas jaankari, naam ya baat ko bhulane/mitane ko kahe.

## Steps
1. Pehle pakdo ki kya mitana hai (exact baat). Andaze se bahut kuch mat mitao.
2. Voice me `forget_memory`; chat me `memory_search` se mili entries ka `memory_delete` (id se, ek-ek). Zaroorat ho to `memory_list`.
3. Delete ke baad `memory_search` se dobara dekho ki wo ab nahi milta.
4. Chat messages mitane ko kahe to `chatbox_read` se exact message dekho, phir `chatbox_delete`; kaunsa message gaya wo batao.
5. Sach batao kya hata aur kya nahi hata (jaise doosre app/Google account ki copy, ya jo tumhare control me nahi). Jo nahi hata uska raasta batao.
6. Saari yaad mitane jaisa bada kaam ho to user ne is message me saaf kaha ho tabhi karo.

## Mat karna
- Mitayi hui baat dobara naye memory me mat likho, na usse jude "yaad" ko jawab me use karo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
