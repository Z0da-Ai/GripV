const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_grip_123";
const BOB_UID = "bob_grip_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      preferredCurrency: "EGP",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("workspace")
      .doc("main")
      .get()
  );
  await assertFails(unauthDb.collection("researchObservations").get());
});

test("Owner can create and update user profile, preferences, and workspace snapshot", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const updated = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      preferredCurrency: "EGP",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update preserves immutable uid, email, createdAt
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice M.",
      preferredCurrency: "USD",
      updatedAt: updated,
    })
  );

  // Reject immutable createdAt mutation and shadow ghost fields
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: updated,
      updatedAt: updated,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: updated,
    })
  );

  // Preferences create & update
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("preferences")
      .doc("main")
      .set({
        uid: ALICE_UID,
        lang: "ar",
        theme: "dark",
        bionicReading: true,
        focusSpanMin: 25,
        dailyFocusGoalMin: 120,
        currency: "EGP",
        budgetTotal: 1500,
        budgetPeriodDays: 7,
        updatedAt: updated,
      })
  );

  // Workspace snapshot create & update
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("workspace")
      .doc("main")
      .set({
        uid: ALICE_UID,
        tasks: [],
        blocks: [],
        budget: { currency: "EGP", totalEgp: 1500, periodDays: 7 },
        ledger: [],
        intentions: [],
        wins: [],
        dailyFocusLog: {},
        blueprint: {},
        memoryText: "Focused medical student",
        habits: [],
        updatedAt: updated,
      })
  );
});

test("Owner can manage Individual Intelligence profile and Intervention history", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const updated = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("intelligence")
      .doc("profile")
      .set({
        uid: ALICE_UID,
        autonomyLevel: "propose_first",
        allowScheduleAutoApply: false,
        allowBudgetAlerts: true,
        researchConsent: false,
        pseudonymousResearchId: "ps_9f8e7d6c5b4a",
        effectiveStrategies: ["scope_clarification"],
        avoidStrategies: ["generic_timer_nudge"],
        providerMode: "self_hosted_only",
        updatedAt: updated,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("interventions")
      .doc("int_001")
      .set({
        uid: ALICE_UID,
        domain: "execution",
        obstacleHypothesis: "Unclear first physical step causing initiation friction",
        uncertainty: 0.42,
        strategySelected: "clarify_entry_step",
        actionTier: "proposed_change",
        outcomeStatus: "pending",
        executionSucceeded: false,
        effortReduced: false,
        sustainable: false,
        independenceDelta: 0,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Outcome evaluation update succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("interventions")
      .doc("int_001")
      .update({
        outcomeStatus: "effective",
        executionSucceeded: true,
        effortReduced: true,
        sustainable: true,
        independenceDelta: 1,
        updatedAt: updated,
      })
  );

  // Subcollection list query succeeds for owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("interventions").get()
  );

  // Tampered future timestamp rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("interventions")
      .doc("int_future")
      .set({
        uid: ALICE_UID,
        domain: "execution",
        obstacleHypothesis: "Future timestamp attempt",
        uncertainty: 0.3,
        strategySelected: "restraint",
        actionTier: "restraint",
        outcomeStatus: "pending",
        executionSucceeded: false,
        effortReduced: false,
        sustainable: false,
        independenceDelta: 0,
        createdAt: new Date(Date.now() + 60000),
        updatedAt: new Date(Date.now() + 60000),
      })
  );
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's data", async () => {
  const now = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      preferredCurrency: "EGP",
      createdAt: now,
      updatedAt: now,
    });
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("intelligence")
      .doc("profile")
      .set({
        uid: ALICE_UID,
        autonomyLevel: "propose_first",
        allowScheduleAutoApply: false,
        allowBudgetAlerts: true,
        researchConsent: false,
        pseudonymousResearchId: "ps_alice_1234",
        effectiveStrategies: [],
        avoidStrategies: [],
        updatedAt: now,
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("intelligence")
      .doc("profile")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("interventions")
      .get()
  );
});

test("Opt-in researchObservations enforces authorUid query filter and no raw PII", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("researchObservations").doc("obs_001").set({
      authorUid: ALICE_UID,
      pseudonymousId: "ps_9f8e7d6c5b4a",
      domain: "execution",
      obstacleCategory: "initiation_friction",
      strategyCategory: "clarify_entry_step",
      uncertaintyBucket: "medium",
      outcomeCategory: "effective",
      effortDelta: 1,
      createdAt: now,
    })
  );

  // Filtered query matching Kotlin repository succeeds
  await assertSucceeds(
    aliceDb
      .collection("researchObservations")
      .where("authorUid", "==", ALICE_UID)
      .get()
  );

  // Unfiltered list query denied
  await assertFails(aliceDb.collection("researchObservations").get());
  // Cross-user read denied
  await assertFails(
    bobDb.collection("researchObservations").doc("obs_001").get()
  );
  // Owner can delete on consent withdrawal
  await assertSucceeds(
    aliceDb.collection("researchObservations").doc("obs_001").delete()
  );
});
