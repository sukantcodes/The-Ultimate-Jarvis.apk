---
name: remember-products
description: Dikhaye gaye products ko naam wali list (wishlist) me save karna aur baad me wapas dikhana
---
# Remember Products
Jab user kahe "ye product yaad rakho/save karo", "meri wishlist dikhao", ya list me joddna/hatana.

## Steps
1. Sirf wahi product save karo jo user ne chuna. List ka naam user ke shabdon me, ya "wishlist".
2. Save: `memory_save` (category products) me ek line: list ka naam | product | daam | store | link | tarikh. Pehle `memory_search` se dekho ki wahi product us list me pehle se hai kya (duplicate nahi).
3. Dikhana: `memory_search` (query list ka naam) se nikalo aur saaf bhasha me batao (naam, daam, store). Daam badal gaya ho sakta hai; naya daam chahiye to live-page-checks.
4. Hatana/badalna: `memory_delete` (id se); phir list dobara dikhao. List khaali ho jaye to bata do.
5. Link se product save karna ho to `web_fetch` se page par dekho ki sach me wahi product hai; na khule to kuch save mat karo aur batao.

## Dhyan
- Product cards jaisa fancy view nahi hai; seedhi list do.
- Login, card ya address jaisi cheezein kabhi mat save karo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
