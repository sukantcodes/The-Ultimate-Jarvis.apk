---
name: groceries
description: Grocery list, hafte ka restock, recipe ka saaman. Blinkit par seedha order ya cart ho to blinkit-shopping
---
# Groceries
Jab user grocery list, hafte ka saamaan ya recipe ke ingredients chahe. (Blinkit par seedha order ke liye blinkit-shopping.)

## Steps
1. Pakdo: list, ya restock, ya kisi dish/hafte ka menu. Kitne log, parhez, budget.
2. List banao: item, matra, jo ghar me hai use hatao (user se poochho ya unki list se). `create_document` (md/xlsx) me ya bolkar.
3. Blinkit par ho sakta ho to blinkit-shopping ke tools (`blinkit_search`, `blinkit_compare`, `blinkit_budget_plan`, `blinkit_cart`); aakhri order uski gate ke saath (summary padhna aur user ka naya "haan").
4. Doosri service (BigBasket/Zepto/Instamart/DMart) ho to `open_app` + `inspect_screen`/`click_ui_element` se items cart me daalo. Sahi item/variant/matra har baar screen se check.
5. Delivery ya pickup, pin code/address, slot dekho; address mat badlo jab tak user ne saved address ka naam na liya ho.
6. Payment aur "Place order" user ka: "cart taiyaar hai, aap pay kar dijiye". Confirmation dikhe tab hi "ho gaya".

## Mat karna
- Kam stock par chupke se doosra brand mat daalo; user ko batao.
- OTP/PIN kabhi nahi.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
- Payment aur aakhri "Place order/Book/Pay" Jarvis nahi karta: checkout tak le jao aur user ko bolo khud pay kare. Card, UPI PIN, OTP, ID number kabhi type mat karo.
- Screen par tap/type (`click_ui_element`, `type_text`) sirf voice mode me chalta hai. Chat me sirf `open_app` aur `inspect_screen` se kholna-padhna ho sakta hai; baaki steps user ko batao ya voice me karwane ko kaho.
