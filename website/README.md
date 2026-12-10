# JARVIS Official Website

Production Next.js site for the JARVIS Android assistant. The website is isolated under `website/` so it cannot alter the Android build or existing Supabase app services.

## Local setup

1. Copy `.env.example` to `.env.local` and add the public Supabase publishable key.
2. Run `npm install`.
3. Run `npm run dev`.
4. Before deployment, run `npm run typecheck`, `npm run test`, and `npm run build`.

## Security

Never expose `SUPABASE_SERVICE_ROLE_KEY`, GitHub tokens, owner IDs, or anti-spam secrets through variables prefixed with `NEXT_PUBLIC_`. Public content reads use RLS. Owner mutations run on the server after Supabase authentication and owner allow-list checks.

## Optional authored motion assets

The WebGL hero has a production Three.js fallback. Set `NEXT_PUBLIC_SPLINE_SCENE_URL` and `NEXT_PUBLIC_RIVE_ORB_URL` only after the final optimized Spline and Rive files are authored and reviewed. Their absence never blocks rendering.
