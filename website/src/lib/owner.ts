import { redirect } from "next/navigation";
import { createSupabaseServerClient } from "@/lib/supabase/server";
export async function requireOwner() { const supabase = await createSupabaseServerClient(); if (!supabase) redirect("/owner/login?error=configuration"); const { data:{user} } = await supabase.auth.getUser(); if (!user) redirect("/owner/login"); const { data } = await supabase.from("website_admins").select("role").eq("user_id",user.id).maybeSingle(); if (!data) redirect("/owner/login?error=forbidden"); return { supabase, user, role: data.role as "owner"|"editor"|"support" }; }
