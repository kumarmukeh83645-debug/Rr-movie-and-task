const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_vox_123";
const BOB_UID = "bob_vox_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("voiceSamples").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("speechHistory").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("voicePreferences").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("voiceSamples").doc("hr_bhai").set({
      userId: ALICE_UID,
      voiceId: "hr_bhai",
      voiceName: "Theth Haryanvi Bhai",
      modelUsed: "gemini-3.8-flash-lite-tts",
      sampleText: "Ram Ram bhai",
      mimeType: "audio/wav",
      audioBase64: "UklGRiQAAABXQVZFZm10IBAAAAABAAEA",
      durationMs: 3200,
      locked: true,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Owner can create and read permanently locked voiceSample, update is forbidden", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const sampleRef = aliceDb.collection("users").doc(ALICE_UID).collection("voiceSamples").doc("hr_bhai");
  await assertSucceeds(
    sampleRef.set({
      userId: ALICE_UID,
      voiceId: "hr_bhai",
      voiceName: "Theth Haryanvi Bhai",
      modelUsed: "gemini-3.8-flash-lite-tts",
      sampleText: "Ram Ram bhai, keda haal se aaj ka?",
      mimeType: "audio/wav",
      audioBase64: "UklGRiQAAABXQVZFZm10IBAAAAABAAEA",
      durationMs: 3500,
      locked: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("voiceSamples").get());
  await assertSucceeds(sampleRef.get());

  // Sample is permanently locked against overwrite/update
  await assertFails(sampleRef.update({ locked: false, updatedAt: new Date(Date.now() - 500) }));

  // Reject ghost field & future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("voiceSamples").doc("hr_tau").set({
      userId: ALICE_UID,
      voiceId: "hr_tau",
      voiceName: "Haryanvi Tau",
      modelUsed: "gemini-3.8-flash-lite-tts",
      sampleText: "Baith ja beta",
      mimeType: "audio/wav",
      audioBase64: "UklGRiQAAABXQVZFZm10IBAAAAABAAEA",
      durationMs: 3000,
      locked: true,
      isAdmin: true,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Owner can create, list, partially update, and delete speechHistory", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const histRef = aliceDb.collection("users").doc(ALICE_UID).collection("speechHistory").doc("hist_1");

  await assertSucceeds(
    histRef.set({
      userId: ALICE_UID,
      voiceId: "hr_bhai",
      voiceName: "Theth Haryanvi Bhai",
      languageLabel: "Haryanvi",
      styleLabel: "Heavy & Confident",
      scriptText: "Aaj gym mein tagda workout karange!",
      dialogueMode: false,
      modelUsed: "gemini-3.8-flash-lite-tts",
      speed: 1.0,
      masteringPreset: "Studio Warmth",
      durationMs: 4100,
      mimeType: "audio/wav",
      audioBase64: "UklGRiQAAABXQVZFZm10IBAAAAABAAEA",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("speechHistory").get());
  await assertSucceeds(
    histRef.update({
      styleLabel: "Updated Studio Label",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Immutable createdAt cannot change
  await assertFails(
    histRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(histRef.delete());
});

test("Owner can save and update voicePreferences; cross-user access fails", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 4000);
  const prefRef = aliceDb.collection("users").doc(ALICE_UID).collection("voicePreferences").doc("default");

  await assertSucceeds(
    prefRef.set({
      userId: ALICE_UID,
      voiceId: "hr_bhai",
      voiceModel: "gemini-3.8-flash-lite-tts",
      speakingSpeed: 1.0,
      masteringPreset: "Studio Warmth",
      bassGainDb: 3.5,
      clarityGainDb: 2.5,
      normalizeVolume: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    prefRef.update({
      voiceId: "hr_tau",
      speakingSpeed: 1.1,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob cannot read or write Alice's voiceSamples, speechHistory, or voicePreferences
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("voiceSamples").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("speechHistory").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("voicePreferences").doc("default").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("voicePreferences").doc("default").update({
      voiceId: "hacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
