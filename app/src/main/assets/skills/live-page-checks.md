---
name: live-page-checks
description: Kisi store par product ka abhi ka price, stock ya availability dekhna, page padh kar
---
# Price and Stock Check
Jab user ek khaas product ka aaj ka daam ya stock dekhna chahe, ek baar ya baar-baar.

## Steps
1. Exact product ka page lo: user ka diya link, ya `web_search` se mila. Search result ka snippet kaafi nahi; product page khud padho.
2. Amazon/Blinkit par ho to `amazon_search`/`amazon_open_product` ya `blinkit_search` use karo. Baaki sites par `web_fetch` pehle; jab page JavaScript se bharta ho to `browser_open`.
3. Jawab tabhi do jab page wahi product ho, aur uske text me price/stock saaf likha ho. Robot-check, access-denied, error ya alag product ka page ho to nahi maano.
4. Jawab me page ka link aur kab dekha (samay) likho. Variant (size/colour/seller) alag ho sakta hai, wo bhi batao.
5. Page na khule ya jawab saaf na ho to "pakka nahi pata" bolo; andaza nahi.

## Mat karna
- CAPTCHA mat todo, login mat karo, kisi site ka block mat todo. Block ho to ruk jao.
- Pichhla/cached price ko abhi ka mat batao.
- Order ya payment yahan nahi hoti; wo amazon-shopping/blinkit-shopping ki gated process se.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
