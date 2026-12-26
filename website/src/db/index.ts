import { Pool } from "@neondatabase/serverless";
import { drizzle, type NeonDatabase } from "drizzle-orm/neon-serverless";
import * as schema from "./schema";

export type JarvisDb = NeonDatabase<typeof schema>;

let cachedPool: Pool | null = null;
let cachedDb: JarvisDb | null = null;

export function isDatabaseConfigured(): boolean {
  const url = process.env.DATABASE_URL?.trim();
  return Boolean(url && (url.startsWith("postgres://") || url.startsWith("postgresql://")));
}

/**
 * Lazy Neon serverless Postgres client supporting full ACID transactions (`SELECT ... FOR UPDATE`).
 * Never connects at module import time so `next build` works cleanly without runtime secrets.
 */
export function getDb(): JarvisDb {
  if (cachedDb) return cachedDb;
  const connectionString = process.env.DATABASE_URL?.trim();
  if (!connectionString) {
    throw new Error("DATABASE_URL is not configured for the Neon backend.");
  }
  cachedPool = new Pool({ connectionString });
  cachedDb = drizzle(cachedPool, { schema });
  return cachedDb;
}

export function getPool(): Pool {
  if (!cachedPool) getDb();
  return cachedPool!;
}

export { schema };
