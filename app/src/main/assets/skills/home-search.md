---
name: home-search
description: Kharidne/kiraye ke ghar dhoondhna aur compare karna: price, mahine ka kharch, location; visits ki planning
---
# Home Search
Jab user ghar/flat/PG kharidna ya kiraye par lena chahe.

## Steps
1. Jo area, budget, zaroorat aur samay user ne bataya usse turant search shuru karo; sirf wahi poochho jo bina uske kaam rok de.
2. Us shehar ke bade listing portals aur agent/owner ke apne page `web_search` + `web_fetch` se dekho. Ek hi property ke duplicate hatao.
3. Har ghar: asking price/kiraya, status, layout, umar/halat, maintenance aur society charges, deposit. Listing ke tathya aur andaaze alag rakho; jo nahi likha use "nahi likha" kaho.
4. Mahine ka kul kharch dekho, sirf price nahi (EMI ya kiraya + maintenance + bijli/paani + aana-jaana). `maps_find_nearby` aur `maps_navigate` se office/school tak ka safar.
5. 3-5 ghar tradeoff ke saath (kam kharch, kam safar, zyada jagah), har ek ka link aur kyun.
6. Visit ki planning tabhi jab user kahe: open house ko booking nahi chahiye, private visit ke liye agent ki confirmation chahiye. Calendar me daalna ho to google-calendar-planner. Jab tak agent ne confirm na kiya ho, "tour book ho gaya" mat bolo.

## Mat karna
- Token/advance ya kisi ko paisa bhejne ka kaam yahan nahi; ye user khud karega. Fake broker/advance maangne wale listing ke baare me chetavni do.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
