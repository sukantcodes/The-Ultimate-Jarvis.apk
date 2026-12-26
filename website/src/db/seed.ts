import { readFileSync } from "node:fs";
import path from "node:path";
import { getPool } from "./index";

async function main() {
  const migrationPath = path.join(process.cwd(), "src/db/migrations/0001_init_jarvis_pro.sql");
  const sql = readFileSync(migrationPath, "utf8");
  const pool = getPool();
  await pool.query(sql);
  console.log("✅ JARVIS Pro Neon schema & initial seed applied successfully.");
  await pool.end();
}

main().catch((err) => {
  console.error("❌ Failed to apply Neon schema & seed:", err);
  process.exit(1);
});
