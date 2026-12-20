const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const LYOVA_UID = "lyova_uid_1";
const ULYASHA_UID = "ulyasha_uid_2";
const STRANGER_UID = "stranger_uid_3";
const COUPLE_ID = "AB12CD34";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastTime(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users cannot read or write users or couples", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("users").doc(LYOVA_UID).get());
  await assertFails(db.collection("couples").doc(COUPLE_ID).get());
  await assertFails(
    db.collection("couples").doc(COUPLE_ID).set({
      ownerUid: LYOVA_UID,
      memberUids: [LYOVA_UID],
      lyovaStatus: "",
      lyovaMoodUpdatedAt: 0,
      ulyashaStatus: "",
      ulyashaMoodUpdatedAt: 0,
      hugCount: 0,
      lastHugAt: 0,
      createdAt: pastTime(),
      updatedAt: pastTime(),
    })
  );
});

test("User profile enforces strict ownership and schema", async () => {
  const lyovaDb = testEnv.authenticatedContext(LYOVA_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID).firestore();

  await assertSucceeds(
    lyovaDb.collection("users").doc(LYOVA_UID).set({
      userId: LYOVA_UID,
      role: "LYOVA",
      displayName: "Лёва",
      coupleId: COUPLE_ID,
      createdAt: pastTime(),
      updatedAt: pastTime(),
    })
  );

  // Stranger cannot read or list
  await assertFails(strangerDb.collection("users").doc(LYOVA_UID).get());
  await assertFails(lyovaDb.collection("users").get());

  // Ghost field rejected
  await assertFails(
    lyovaDb.collection("users").doc(LYOVA_UID).update({
      isAdmin: true,
      updatedAt: pastTime(1000),
    })
  );

  // Future timestamp rejected
  await assertFails(
    lyovaDb.collection("users").doc(LYOVA_UID).update({
      displayName: "Лёва М",
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Partner can create couple, second partner joins via code, stranger blocked", async () => {
  const lyovaDb = testEnv.authenticatedContext(LYOVA_UID).firestore();
  const ulyashaDb = testEnv.authenticatedContext(ULYASHA_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID).firestore();
  const created = pastTime(10000);

  await assertSucceeds(
    lyovaDb.collection("couples").doc(COUPLE_ID).set({
      ownerUid: LYOVA_UID,
      memberUids: [LYOVA_UID],
      lyovaStatus: "",
      lyovaMoodUpdatedAt: 0,
      ulyashaStatus: "",
      ulyashaMoodUpdatedAt: 0,
      hugCount: 0,
      lastHugAt: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Stranger cannot read before joining, cannot list all couples
  await assertFails(strangerDb.collection("couples").doc(COUPLE_ID).get());
  await assertFails(strangerDb.collection("couples").get());

  // Second partner joins via invite code (arrayUnion -> 2 members)
  await assertSucceeds(
    ulyashaDb.collection("couples").doc(COUPLE_ID).update({
      memberUids: [LYOVA_UID, ULYASHA_UID],
      updatedAt: pastTime(2000),
    })
  );

  // Third person cannot join (size > 2)
  await assertFails(
    strangerDb.collection("couples").doc(COUPLE_ID).update({
      memberUids: [LYOVA_UID, ULYASHA_UID, STRANGER_UID],
      updatedAt: pastTime(1000),
    })
  );

  // Both members can read couple doc and update mood/hug
  await assertSucceeds(ulyashaDb.collection("couples").doc(COUPLE_ID).get());
  await assertSucceeds(
    lyovaDb.collection("couples").doc(COUPLE_ID).update({
      lyovaMood: "IN_LOVE",
      lyovaStatus: "Думаю о тебе",
      lyovaMoodUpdatedAt: Date.now(),
      updatedAt: pastTime(1000),
    })
  );
  await assertSucceeds(
    ulyashaDb.collection("couples").doc(COUPLE_ID).update({
      hugCount: 1,
      lastHugBy: "ULYASHA",
      lastHugAt: Date.now(),
      updatedAt: pastTime(500),
    })
  );

  // Arbitrary hugCount jump rejected
  await assertFails(
    ulyashaDb.collection("couples").doc(COUPLE_ID).update({
      hugCount: 99,
      lastHugBy: "ULYASHA",
      lastHugAt: Date.now(),
      updatedAt: pastTime(200),
    })
  );

  // Unfiltered query on /couples fails; filtered query succeeds
  await assertSucceeds(
    ulyashaDb.collection("couples").where("memberUids", "array-contains", ULYASHA_UID).get()
  );
});

test("Shared notes, ideas, special dates, memories enforce membership and query filters", async () => {
  const lyovaDb = testEnv.authenticatedContext(LYOVA_UID).firestore();
  const ulyashaDb = testEnv.authenticatedContext(ULYASHA_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(STRANGER_UID).firestore();
  const created = pastTime(10000);

  await lyovaDb.collection("couples").doc(COUPLE_ID).set({
    ownerUid: LYOVA_UID,
    memberUids: [LYOVA_UID],
    lyovaStatus: "",
    lyovaMoodUpdatedAt: 0,
    ulyashaStatus: "",
    ulyashaMoodUpdatedAt: 0,
    hugCount: 0,
    lastHugAt: 0,
    createdAt: created,
    updatedAt: created,
  });

  // Note created before Ulyasha joins
  await assertSucceeds(
    lyovaDb.collection("couples").doc(COUPLE_ID).collection("notes").doc("note_1").set({
      authorUid: LYOVA_UID,
      author: "LYOVA",
      memberUids: [LYOVA_UID],
      title: "Привет",
      body: "Очень скучаю по тебе",
      category: "MISS_YOU",
      paperTint: "PEACH",
      favorite: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Unfiltered list rejected; @DocumentId `id` field rejected
  await assertFails(lyovaDb.collection("couples").doc(COUPLE_ID).collection("notes").get());
  await assertFails(
    lyovaDb.collection("couples").doc(COUPLE_ID).collection("notes").doc("note_bad").set({
      id: "note_bad",
      authorUid: LYOVA_UID,
      author: "LYOVA",
      memberUids: [LYOVA_UID],
      title: "",
      body: "Test",
      category: "COMPLIMENT",
      paperTint: "CREAM",
      favorite: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Ulyasha joins couple
  await assertSucceeds(
    ulyashaDb.collection("couples").doc(COUPLE_ID).update({
      memberUids: [LYOVA_UID, ULYASHA_UID],
      updatedAt: pastTime(5000),
    })
  );

  // Lyova backfills memberUids on existing note so Ulyasha sees it
  await assertSucceeds(
    lyovaDb.collection("couples").doc(COUPLE_ID).collection("notes").doc("note_1").update({
      memberUids: [LYOVA_UID, ULYASHA_UID],
      updatedAt: pastTime(2000),
    })
  );

  // Filtered query succeeds for Ulyasha, stranger denied
  await assertSucceeds(
    ulyashaDb
      .collection("couples")
      .doc(COUPLE_ID)
      .collection("notes")
      .where("memberUids", "array-contains", ULYASHA_UID)
      .get()
  );
  await assertFails(
    strangerDb
      .collection("couples")
      .doc(COUPLE_ID)
      .collection("notes")
      .doc("note_1")
      .get()
  );
  await assertFails(
    strangerDb
      .collection("couples")
      .doc(COUPLE_ID)
      .collection("notes")
      .where("memberUids", "array-contains", LYOVA_UID)
      .get()
  );

  // Ulyasha can toggle favorite on shared note
  await assertSucceeds(
    ulyashaDb.collection("couples").doc(COUPLE_ID).collection("notes").doc("note_1").update({
      favorite: true,
      updatedAt: pastTime(1000),
    })
  );

  // Stranger cannot create note in couple space
  await assertFails(
    strangerDb.collection("couples").doc(COUPLE_ID).collection("notes").doc("note_x").set({
      authorUid: STRANGER_UID,
      author: "LYOVA",
      memberUids: [STRANGER_UID],
      title: "",
      body: "Hack",
      category: "COMPLIMENT",
      paperTint: "CREAM",
      favorite: false,
      createdAt: pastTime(1000),
      updatedAt: pastTime(1000),
    })
  );

  // Ideas, specialDates, memories CRUD smoke
  await assertSucceeds(
    ulyashaDb.collection("couples").doc(COUPLE_ID).collection("ideas").doc("idea_1").set({
      authorUid: ULYASHA_UID,
      author: "ULYASHA",
      memberUids: [LYOVA_UID, ULYASHA_UID],
      title: "Пикник на закате",
      details: "С пледом и чаем",
      category: "DATE",
      done: false,
      favorite: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    lyovaDb.collection("couples").doc(COUPLE_ID).collection("ideas").doc("idea_1").update({
      done: true,
      updatedAt: pastTime(1000),
    })
  );
  await assertSucceeds(
    lyovaDb.collection("couples").doc(COUPLE_ID).collection("specialDates").doc("date_1").set({
      authorUid: LYOVA_UID,
      memberUids: [LYOVA_UID, ULYASHA_UID],
      title: "Годовщина",
      epochDay: 19857,
      repeatsYearly: true,
      iconKey: "HEART",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    ulyashaDb.collection("couples").doc(COUPLE_ID).collection("memories").doc("mem_1").set({
      authorUid: ULYASHA_UID,
      author: "ULYASHA",
      memberUids: [LYOVA_UID, ULYASHA_UID],
      title: "Прогулка под дождём",
      story: "Было очень уютно",
      epochDay: 20400,
      createdAt: created,
      updatedAt: created,
    })
  );
});
