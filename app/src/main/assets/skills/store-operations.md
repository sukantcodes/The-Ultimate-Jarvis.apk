---
name: store-operations
description: Online dukaan ka catalog, stock, orders, refund aur dispatch sambhalna; sirf jo maanga wahi badalna
---
# Online Store Operations
Jab user apni online dukaan (Shopify/WooCommerce/Meesho/Amazon seller) ke product, stock, order ya refund par madad chahe.

## Steps
1. Pakdo kaun sa platform aur kya badalna hai. Dukaan ka seedha API tool abhi nahi hai; kaam ya to user ki bheji sheet/CSV par, ya `browser_open` me user ke login ke saath (user login kare, main password nahi maangta).
2. Catalog/stock sheet `create_document` (xlsx/csv) me banao ya sudharo: SKU, naam, daam, stock, tasveer link. Bulk import ke liye platform ka format dekho (`web_search` + `web_fetch`).
3. Badlaav se pehle current halat padho. Sirf wahi badlo jo user ne kaha. Ek baar me ek badlaav; pehle 1 product par test, phir baaki chhote batch.
4. Har badlaav ke baad dobara padh kar check karo (daam/stock sahi aaya). Phir hi "ho gaya".
5. Refund/order cancel: order ka status aur policy padho; ye paise ka kaam hai: sirf jab user ne is message me saaf kaha, aur order number batakar.
6. Customer ko jawab ka draft `create_gmail_draft` ya text me do.

## Mat karna
- Customer ka private data (phone, address) kisi doosri jagah mat bhejo.
- Dukaan ka password/OTP Jarvis ko mat do.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
