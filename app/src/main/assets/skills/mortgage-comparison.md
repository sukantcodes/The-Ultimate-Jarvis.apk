---
name: mortgage-comparison
description: Home-loan offers ko ek jaise assumptions par compare karna: rate, fees, EMI, kul kharch
---
# Home Loan Comparison
Jab user do ya zyada home-loan offers compare karna ya EMI/affordability dekhna chahe.

## Steps
1. Ek jaisi shartein lo: loan amount, tenure, rate type (fixed/floating), processing fee, prepayment rules, rate kab ki hai. Jo missing hai use saaf "missing" likho. Advertised rate personal offer nahi hoti.
2. Har offer ke liye: rate, processing/admin fee, insurance, charges, kul cash jo shuru me lagega, aur EMI. EMI = P x r x (1+r)^n / ((1+r)^n - 1), r = mahine ki dar, n = mahine.
3. Floating rate me benchmark (jaise repo-linked) aur spread batao. Rate badalne par EMI ya tenure par asar samjhao.
4. Kul byaaj poore tenure ka, aur ek taraf ke zyada fees kitne mahine me vasool hote hain (break-even), us hisaab se jitne saal loan rakhna hai.
5. Table `create_document` (xlsx, formulas) me; sabse mazboot 2-3 offers aur unke tradeoff batao. Lender ke official dastaavez/quote (sanction letter, key fact statement) ko hi sach maano.
6. Lender ko details bhejna ho to sirf wahi jo user ne kaha. "Approved/locked/booked" tabhi bolo jab lender ka likha hua saboot ho.

## Mat karna
- PAN/Aadhaar/income proof ya OTP khud kisi site par mat bharo.
- Loan lene ki pakki salah mat do; tathya aur tulna do.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
