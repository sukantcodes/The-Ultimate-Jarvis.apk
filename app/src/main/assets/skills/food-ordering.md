---
name: food-ordering
description: Khana order: restaurant, menu, cart tak; payment user ka. Grocery/saaman ke liye blinkit-shopping ya groceries
---
# Food Ordering
Jab user khana mangwana chahe (Zomato/Swiggy/restaurant ka apna app). Grocery/saamaan ke liye blinkit-shopping ya groceries.

## Steps
1. Pakdo: kya khana, kitne log, budget, veg/non-veg/allergy, delivery ya pickup, kitni der me.
2. Restaurant chunne ke liye `maps_find_nearby` (query, radius_km) aur `web_search` se menu/daam. Compare tabhi jab user maange.
3. Order ke liye user ka app khologe: `open_app` (Zomato/Swiggy), phir `inspect_screen` + `click_ui_element` + `type_text` se restaurant search karke items cart me daalo. Har step me screen padh kar dekho ki sahi item gaya.
4. Cart me item, quantity, total (fees ke saath) aur address dekho aur user ko bolo. Address kabhi apne aap mat badlo.
5. Payment aur "Place order" ka aakhri tap user khud karega: "Cart taiyaar hai, ab aap pay kar dijiye." Jab tak order ka confirmation screen/mail na dikhe, "order ho gaya" mat bolo.

## Mat karna
- Card/UPI PIN/OTP kabhi nahi. Offer/coupon ka jhootha daava nahi.
- Allergy ke bare me andaza nahi; menu me jo likha wahi, aur restaurant se puchne ko kaho.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
- Payment aur aakhri "Place order/Book/Pay" Jarvis nahi karta: checkout tak le jao aur user ko bolo khud pay kare. Card, UPI PIN, OTP, ID number kabhi type mat karo.
- Screen par tap/type (`click_ui_element`, `type_text`) sirf voice mode me chalta hai. Chat me sirf `open_app` aur `inspect_screen` se kholna-padhna ho sakta hai; baaki steps user ko batao ya voice me karwane ko kaho.
