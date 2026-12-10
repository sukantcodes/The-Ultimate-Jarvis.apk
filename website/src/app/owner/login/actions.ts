"use server";
import { redirect } from "next/navigation";
import { createSupabaseServerClient } from "@/lib/supabase/server";
export async function ownerLogin(formData: FormData) { const supabase = await createSupabaseServerClient(); if (!supabase) redirect("/owner/login?error=configuration"); const email=String(formData.get("email")||"").trim(), password=String(formData.get("password")||""); const { error } = await supabase.auth.signInWithPassword({email,password}); if (error) redirect("/owner/login?error=credentials"); redirect("/owner"); }
export async function ownerLogout() { const supabase=await createSupabaseServerClient(); await supabase?.auth.signOut(); redirect("/owner/login"); }
