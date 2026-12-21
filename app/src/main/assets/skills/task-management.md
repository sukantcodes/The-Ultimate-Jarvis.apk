---
name: task-management
description: User ke kaam (to-do) likhna, sudharna aur poora karna; saaf agla kadam, tarikh aur reminder ke saath
---
# Task Management
Jab user kaam note karna, list dekhna, due date/reminder lagana ya kaam khatam karna chahe.

## Steps
1. Apni checklist (`todo_write`, kaam ke beech ke steps) aur user ki to-do alag rakho. User ke kaam usme mat daalo.
2. User ke kaam ek jagah rakho: ya to jo app wo use karta hai (Google Keep/Tasks) ya default me `memory_save` (category tasks) me ek-ek line: kaam | due | kahan se aaya. Banane se pehle `memory_search` se dekho ki wahi kaam pehle se hai kya.
3. Task ka naam agla thos kaam ho ("Dana ko signed lease mail karna"). Project aur uske kaam alag; roz ki aadat alag.
4. Due date tabhi jab asli deadline ho. Reminder chahiye to `clock_set_alarm` (AM/PM kabhi andaza nahi; na bataye to ek sawaal).
5. Badalne se pehle current task padho; sirf wahi badlo jo kaha. Poora ho gaya to `memory_delete` ya "done" likho aur ek line me batao.
6. Lambe/background kaam ke liye `task_plan` + `task_run`.

## Mat karna
- App jo promise nahi karta (jaise samay par alert) wo promise mat karo.
- Kisi aur ko kaam assign mat karo jab tak user na kahe.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
