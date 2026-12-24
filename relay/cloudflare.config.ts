import { bindings, defineConfig } from "cf/config";

// The D1 ID is printed by `cf d1 create`; set it before the first deploy.
const databaseId = process.env.NOTIFLOW_RELAY_D1_ID ?? "89991b76-5532-47b4-a2ee-48637d5c01a1";

export default defineConfig({
  worker: {
    name: "notiflow-relay",
    compatibilityDate: "2026-12-01",
    entrypoint: "src/index.ts",
    env: {
      FIREBASE_PROJECT_ID: bindings.text("notiflow-s07142"),
      DB: bindings.d1({ name: "notiflow-relay", id: databaseId }),
      FCM_SERVICE_ACCOUNT: bindings.secret(),
    },
  },
});
