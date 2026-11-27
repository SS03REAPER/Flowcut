const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_studio_uid";
const BOB_UID = "bob_studio_uid";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProfilePayload(uid, ts) {
  return {
    userId: uid,
    artistAlias: "MC FlowCut",
    preferredBufferMode: "LOW_LATENCY",
    defaultTargetLufs: -14.0,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validSessionPayload(uid, ts) {
  return {
    userId: uid,
    title: "Late Night 140 Freestyle",
    beatName: "Obsidian Trap 140",
    beatBpm: 140,
    routingMode: "DUAL_STEM_INTERNAL",
    durationMs: 42500,
    sampleRate: 44100,
    noiseFloorDb: -54.2,
    peakDb: -2.4,
    vocalGainDb: 2.5,
    beatGainDb: -3.0,
    latencyOffsetMs: 0,
    noiseGateDb: -48.0,
    highPassHz: 90,
    eqLowDb: -1.5,
    eqMidDb: 2.5,
    eqHighDb: 3.0,
    compThresholdDb: -18.0,
    compRatio: 3.5,
    targetLufs: -14.0,
    autoNormalizeEnabled: true,
    aiCleanedApplied: false,
    status: "RAW",
    createdAt: ts,
    updatedAt: ts,
  };
}

function validReleasePayload(uid, sessionId, ts) {
  return {
    userId: uid,
    sessionId,
    trackTitle: "Midnight Freestyle (Master)",
    artistName: "MC FlowCut",
    genre: "Hip-Hop / Rap",
    moodTags: "energetic, late-night, raw",
    bioPitch: "One-take mobile studio cut mastered to -14 LUFS.",
    targetPlatform: "SoundCloud",
    masteredFormat: "WAV_24",
    lufsVerified: true,
    status: "READY",
    createdAt: ts,
    updatedAt: ts,
  };
}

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

test("Unauthenticated users cannot read or write studio data", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").set(validSessionPayload(ALICE_UID, ts)));
});

test("Cross-user isolation: Bob cannot access or modify Alice's profile, sessions, or releases", async () => {
  const ts = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID, ts));
    await db.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").set(validSessionPayload(ALICE_UID, ts));
    await db.collection("users").doc(ALICE_UID).collection("releases").doc("rel_1").set(validReleasePayload(ALICE_UID, "sess_1", ts));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").update({ title: "Hijacked", updatedAt: new Date(Date.now() - 1000) }));
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("releases").doc("rel_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("releases").doc("rel_1").delete());
});

test("Owner can create and update StudioProfile, FreestyleSession (Mix & AI actions), and DistributionRelease", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Profile create + update
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID, created)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).update({
    preferredBufferMode: "ECO_LOW_CPU",
    updatedAt: new Date(Date.now() - 2000),
  }));

  // Session create (Kotlin omits null aiSummary and @DocumentId id)
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").set(validSessionPayload(ALICE_UID, created)));

  // List sessions (subcollection wildcard scope)
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").get());

  // Mix & Master partial update
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").update({
    vocalGainDb: 3.5,
    beatGainDb: -2.0,
    latencyOffsetMs: -18,
    status: "MIXED",
    updatedAt: new Date(Date.now() - 1500),
  }));

  // AI Cleanup & Mastering partial update
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1").update({
    noiseGateDb: -44.0,
    highPassHz: 105,
    eqLowDb: -2.0,
    eqMidDb: 3.0,
    eqHighDb: 3.5,
    compThresholdDb: -20.0,
    compRatio: 4.0,
    targetLufs: -14.0,
    autoNormalizeEnabled: true,
    aiCleanedApplied: true,
    aiSummary: "Applied 105Hz rumble cut, -44dB noise gate, and +3.5dB vocal air shelf for crisp -14 LUFS master.",
    status: "MASTERED",
    updatedAt: new Date(Date.now() - 1000),
  }));

  // Release create (references existing sess_1)
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("releases").doc("rel_1").set(validReleasePayload(ALICE_UID, "sess_1", created)));

  // Transition release to DISPATCHED
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("releases").doc("rel_1").update({
    status: "DISPATCHED",
    updatedAt: new Date(Date.now() - 500),
  }));

  // Terminal state locking: DISPATCHED release cannot be modified further
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("releases").doc("rel_1").update({
    trackTitle: "Post-Release Tamper",
    updatedAt: new Date(Date.now() - 200),
  }));
});

test("Security bounds reject ghost fields, @DocumentId 'id', future timestamps, orphaned releases, and invalid ranges", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  // Reject 'id' field on create
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_bad_id").set({
    id: "sess_bad_id",
    ...validSessionPayload(ALICE_UID, ts),
  }));

  // Reject ghost field
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_ghost").set({
    isAdminOverride: true,
    ...validSessionPayload(ALICE_UID, ts),
  }));

  // Reject future timestamp
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_future").set(
    validSessionPayload(ALICE_UID, new Date(Date.now() + 60000))
  ));

  // Reject out-of-range BPM
  const badBpm = validSessionPayload(ALICE_UID, ts);
  badBpm.beatBpm = 999;
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_bpm").set(badBpm));

  // Reject orphaned release when sessionId does not exist
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("releases").doc("rel_orphan").set(
    validReleasePayload(ALICE_UID, "nonexistent_session", ts)
  ));
});
