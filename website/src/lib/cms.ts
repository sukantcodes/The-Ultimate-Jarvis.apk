import { createSupabaseServerClient } from "@/lib/supabase/server";

export type CmsSection = { section_key: string; content: Record<string, unknown>; sort_order: number };

export async function getPublishedSections(pageSlug: string): Promise<CmsSection[]> {
  const supabase = await createSupabaseServerClient();
  if (!supabase) return [];
  const { data, error } = await supabase
    .from("website_sections")
    .select("section_key,content,sort_order,website_pages!inner(slug,status)")
    .eq("website_pages.slug", pageSlug)
    .eq("website_pages.status", "published")
    .eq("status", "published")
    .order("sort_order");
  if (error) return [];
  return (data ?? []) as unknown as CmsSection[];
}
