package id.tsuma.assistant2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.TreeSet;

import org.junit.Test;

/** Uji logika murni CloneLogic: manual, celah, batas 40, label, email, bulk. */
public class CloneLogicTest {

    private static TreeSet<Integer> set(int... numbers) {
        TreeSet<Integer> out = new TreeSet<>();
        for (int n : numbers) out.add(n);
        return out;
    }

    /** Nomor 1..top kecuali yang disebut sesudahnya. */
    private static TreeSet<Integer> upToExcept(int top, int... except) {
        TreeSet<Integer> out = new TreeSet<>();
        for (int n = 1; n <= top; n++) out.add(n);
        for (int n : except) out.remove(n);
        return out;
    }

    private static void assertSuggestion(CloneLogic.ManualCheck check,
                                         int start, int end) {
        assertEquals(start, check.suggestedStart);
        assertEquals(end, check.suggestedEnd);
        // Saran selalu menjaga jumlah target persis.
        assertEquals(check.targetCount, end - start + 1);
    }

    private static void assertNoSuggestion(CloneLogic.ManualCheck check) {
        assertEquals(-1, check.suggestedStart);
        assertEquals(-1, check.suggestedEnd);
    }

    // ---------------------------------------------------------- kasus kunci

    @Test
    public void manualJumpAboveHighestIsRejectedWithSameCountSuggestion() {
        // Tertinggi 16, manual 18-18: 18 tidak bisa tanpa membuat 17.
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(16), 18, 18);
        assertFalse(check.ok);
        assertEquals(16, check.highest);
        assertEquals(1, check.targetCount);
        assertSuggestion(check, 17, 17);
        assertTrue(check.message.contains("VMOSCloud18"));
        assertTrue(check.message.contains("17"));
        assertTrue(check.message.contains("ekstra"));
    }

    @Test
    public void manualExactlyNextIsOk() {
        // Tertinggi 17, manual 18-18: persis berikutnya.
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(17), 18, 18);
        assertTrue(check.ok);
        assertEquals(17, check.highest);
        assertEquals(1, check.targetCount);
    }

    @Test
    public void cloudResumeOriginalScanNoMaskCompletesExact() {
        // Reproduksi cloud 2.0.46: Periksa ulang beberapa menit
        // kembali waiting terbaca 1-23, 23 terbukti tidak dibuat
        // ulang, ketiadaan ekstra belum terbukti, 24/25 tidak ada.
        // Gerbang lama masih menuntut mask metode habis; mask yang
        // belum penuh membuat bukti bawah false walau union exact.
        TreeSet<Integer> baseline = upToExcept(22);
        TreeSet<Integer> seedObserved = upToExcept(23);
        // Nama lama dipertahankan: ini union live 1-23.
        // Jangkar atas hanya bukti atas sejati. Empat bacaan sama/
        // no-progress di tengah grid bukan atas (akar cloud 2.0.57:
        // berhenti di 3 lalu fase bawah tanpa basic/1/2).
        assertTrue(CloneLogic.cloneScanOriginalTopAnchor(
                true, true, 1, 0, false, false));
        assertFalse(CloneLogic.cloneScanOriginalTopAnchor(
                true, false, 3, 3, false, false));
        assertFalse(CloneLogic.cloneScanOriginalTopAnchor(
                true, false, 4, 0, false, false));
        assertFalse(CloneLogic.cloneScanOriginalTopAnchor(
                true, false, 1, 4, false, false));
        assertFalse(CloneLogic.cloneScanOriginalTopAnchor(
                false, true, 4, 4, false, false));
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 3, false, false));
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, 4, false, false));
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 4, true, false));
        assertTrue(CloneLogic.cloneScanOriginalCompleteProof(
                true, true, true, 23, true, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, seedObserved, 23));
        assertFalse(seedObserved.contains(24));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, true, baseline, seedObserved, 23));
        // Parsial bukan izin; ekstra mismatch.
        assertFalse(CloneLogic.cloneCreationAllowedAfterScan(
                false, CloneLogic.CLONE_INTENT_CONFIRM_SENT, true,
                true, baseline, seedObserved, 23));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, upToExcept(24), 23));
    }

    @Test
    public void originalScanUnionAnyCountTopBottomAndEdgeFlicker() {
        int[] counts = {0, 1, 3, 14, 17, 19, 23, 40};
        for (int count : counts) {
            for (boolean startBottom : new boolean[]{false, true}) {
                // Jendela fixture: basic+1-14 di atas, geser 7 nomor
                // tiap swipe, berhenti di tepi. Mulai bawah berarti
                // fase atas swipe balik sampai basic terlihat; union
                // pass baru dimulai di jangkar basic.
                int maxStart = Math.max(0, count - 14);
                int start = startBottom ? maxStart : 0;
                boolean basicAnchored = false;
                TreeSet<Integer> union = new TreeSet<>();
                int guard = 0;
                while (!basicAnchored && guard++ < 20) {
                    boolean basicVisible = start == 0;
                    basicAnchored = CloneLogic
                            .cloneScanOriginalTopAnchor(
                                    true, basicVisible, 1, 0,
                                    false, false);
                    if (!basicAnchored) {
                        assertTrue(union.isEmpty());
                        start = Math.max(0, start - 7);
                    }
                }
                assertTrue("basic anchor count=" + count, basicAnchored);
                for (int n = 1; n <= Math.min(count, 14); n++) {
                    union.add(n);
                }
                int noNew = 0;
                guard = 0;
                while (!CloneLogic.cloneScanOriginalBottomProof(
                        true, noNew, false, false) && guard++ < 30) {
                    start = Math.min(maxStart, start + 7);
                    int before = union.size();
                    for (int n = Math.max(1, start);
                         n <= Math.min(count, start + 14); n++) {
                        union.add(n);
                    }
                    // Flicker tepi sesudah union penuh: nomor terbesar
                    // hilang/muncul lagi di jendela, bukan nomor baru.
                    if (union.size() == count && count > 0
                            && noNew % 2 == 1) {
                        // Jendela flicker tidak mengubah union.
                    }
                    noNew = union.size() == before ? noNew + 1 : 0;
                    if (noNew < 4) {
                        assertFalse(CloneLogic
                                .cloneScanOriginalBottomProof(
                                        true, noNew, false, false));
                    }
                }
                assertEquals("union count=" + count
                        + " startBottom=" + startBottom,
                        upToExcept(count), union);
                assertEquals(4, noNew);
                assertTrue(CloneLogic.cloneScanOriginalCompleteProof(
                        true, true, true, count, true, false, false));
            }
        }
        // Nomor spontan mereset hitungan no-new: 23 muncul sesudah
        // dua bacaan no-new, wajib empat bacaan lagi.
        TreeSet<Integer> union = upToExcept(22);
        int noNew = 2;
        union.add(23);
        noNew = 0;
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, noNew + 3, false, false));
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, noNew + 4, false, false));
        assertEquals(upToExcept(23), union);
    }

    @Test
    public void cloudLagFlingReadingsNotCreditedDragSettleCompletes() {
        // Reproduksi cloud 2.0.48: inventory basic+1-23, 23 murni,
        // visual scan sampai 15-23 + tile, lalu waiting scan belum
        // lengkap terbaca 1-23. Fling 90ms + tick 700ms membuat
        // bacaan basi/jendela lompat terhitung bukti ujung; pass
        // subset. Bacaan ujung sekarang hanya
        // dikreditkan sesudah swipe terkirim + grid menetap.
        assertFalse(CloneLogic.cloneScanEndReadingCredited(
                false, false, 5000L));
        assertFalse(CloneLogic.cloneScanEndReadingCredited(
                false, true, 700L));
        assertFalse(CloneLogic.cloneScanEndReadingCredited(
                true, true, 5000L));
        assertTrue(CloneLogic.cloneScanEndReadingCredited(
                false, true, CloneLogic.CLONE_SCAN_END_SETTLE_MS));
        // Original exact pertama, koridor kanan kedua; drag lambat
        // dan semantik tetap mekanisme berbeda dalam rotasi.
        int[] order = CloneLogic.cloneScanSwipeMethodOrder();
        assertEquals(CloneLogic.SCAN_METHOD_ORIGINAL_CENTER, order[0]);
        assertEquals(CloneLogic.SCAN_METHOD_GESTURE_2, order[1]);
        assertEquals(CloneLogic.SCAN_METHOD_SEMANTIC, order[3]);
        assertEquals(CloneLogic.SCAN_METHOD_DRAG_CENTER, order[5]);
        // Jendela lompat tetap ditolak; jendela drag tumpang tindih
        // dan bersambung persis diterima.
        TreeSet<Integer> top = upToExcept(18);
        TreeSet<Integer> jumped = new TreeSet<>();
        for (int n = 20; n <= 23; n++) jumped.add(n);
        assertFalse(CloneLogic.cloneScanWindowContinuous(top, jumped));
        TreeSet<Integer> overlapped = new TreeSet<>();
        for (int n = 15; n <= 23; n++) overlapped.add(n);
        assertTrue(CloneLogic.cloneScanWindowContinuous(
                top, overlapped));
        // Empat bacaan no-new terredit sesudah drag = bawah;
        // union live exact 1-23 adalah sole addition 23.
        int noNew = 0;
        for (int i = 0; i < 4; i++) {
            if (CloneLogic.cloneScanEndReadingCredited(
                    false, true, 900L)) noNew++;
        }
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, noNew, false, false));
        TreeSet<Integer> baseline = upToExcept(22);
        TreeSet<Integer> pass = upToExcept(23);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(baseline, true, pass, 23));
        assertFalse(pass.contains(24));
        // Diagnostik gerbang lengkap dan aman untuk logcat.
        String diag = CloneLogic.cloneScanDiagnostic(
                "com.pengyou.cloneapp", "com.pengyou.cloneapp",
                "id.tsuma.assistant2", CloneLogic.CLONE_HOST_STRONG, 1,
                true, pass, true, pass, new TreeSet<>(), noNew,
                true, true, false, false,
                false, overlapped, false, false, false);
        assertTrue(diag.contains("root=com.pengyou.cloneapp"));
        assertTrue(diag.contains("terlihat=15\u201323"));
        assertTrue(diag.contains("lompat=false"));
        assertTrue(diag.contains("duplikat=false"));
        assertTrue(diag.contains("terpotong=false"));
        assertFalse(diag.contains("@"));
    }

    @Test
    public void simpleJourneyUnionCompletesShrinksAndRejectsJumpExtra() {
        // Reproduksi cloud 2.0.52 persis: tap/scan jalan, panel
        // penuh, inventory basic+1-23, bawah no-new, tetapi pass
        // akhir basic+1-18 dan hilang=19-23 menolak union jendela
        // live basic+1-23. Keputusan sederhana: inventory adalah
        // union semua jendela kontinu, pass akhir tidak dinilai.
        TreeSet<Integer> journey = new TreeSet<>();
        TreeSet<Integer> previous = null;
        int[][] windows = {{0, 10}, {8, 18}, {16, 23}};
        for (int[] w : windows) {
            TreeSet<Integer> window = new TreeSet<>();
            for (int n = w[0]; n <= w[1]; n++) {
                window.add(n);
                if (n > 0) journey.add(n);
            }
            if (previous != null) {
                assertTrue(CloneLogic.cloneScanWindowContinuous(
                        previous, window));
            }
            previous = window;
        }
        TreeSet<Integer> finalPass = upToExcept(18);
        assertEquals(upToExcept(23), journey);
        assertFalse(journey.equals(finalPass));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false,
                false));
        // Resume exact: 23 sole addition dari baseline 1-22,
        // tidak dibuat ulang, manual 24 tepat boleh, tanpa 25.
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, journey, 23));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, true, upToExcept(22), journey, 23));
        assertTrue(CloneLogic.validateManual(journey, 24, 24).ok);
        assertFalse(journey.contains(25));
        // Tanpa jangkar atas/bawah/konteks, duplikat, terpotong,
        // atau jendela melompat: parsial, bukan inventory/Klon.
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                false, true, true, journey, true, false, false,
                false));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, false, true, journey, true, false, false,
                false));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, false, false, false,
                false));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, true, false,
                false));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, true,
                false));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false,
                true));
        TreeSet<Integer> jumped = new TreeSet<>();
        for (int n = 12; n <= 23; n++) jumped.add(n);
        assertFalse(CloneLogic.cloneScanWindowContinuous(
                upToExcept(10), jumped));
        // Seed/catatan lama saja tidak lengkap: union live kosong
        // tanpa basic/nomor tidak pernah inventory.
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, false, new TreeSet<>(), true, false,
                false, false));
        // Penghapusan manual di luar Tsuma: catatan lama 1-10,
        // Joshua menghapus 6-10, tinggal basic+1-5. Pindai live
        // lengkap mencatat susut apa adanya; tertinggi 5 dan
        // nomor berikutnya 6, bukan ditolak snapshot lama.
        TreeSet<Integer> shrunk = upToExcept(5);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, shrunk, true, false, false,
                false));
        assertEquals(5, CloneLogic.highest(shrunk));
        assertTrue(CloneLogic.validateManual(shrunk, 6, 6).ok);
        assertEquals(6, CloneLogic.job1Continuation(shrunk, 6, 6));
        // Ekstra live masuk union dan jadi mismatch exact sole
        // addition, bukan izin lanjut/membuat ulang.
        TreeSet<Integer> extra = upToExcept(24);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, extra, true, false, false,
                false));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, extra, 23));
        // Sedikit/banyak tanpa hardcode jumlah.
        for (int count : new int[]{0, 1, 3, 14, 23, 40}) {
            assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                    true, true, true, upToExcept(count), true,
                    false, false, false));
        }
    }

    @Test
    public void repeatedTopWindowNeverBottomThenMovementCompletes() {
        // Reproduksi exact cloud 2.0.53: jangkar atas basic+1-18,
        // lalu jendela yang sama persis terbaca lagi sampai
        // no-new=4 dan disebut bawah, padahal baseline 1-22
        // membuktikan 19-22 pasti ada dan target 23 belum
        // terkumpul. Dispatch diterima bukan bukti grid bergerak.
        TreeSet<Integer> baseline = upToExcept(22);
        TreeSet<Integer> journey = upToExcept(18);
        boolean knownMore = !journey.containsAll(baseline);
        assertTrue(knownMore);
        int noMoveMask = 0;
        int noNew = 0;
        java.util.List<Integer> tried = new java.util.ArrayList<>();
        while (!CloneLogic.cloneScanMethodsExhausted(noMoveMask)) {
            int method = CloneLogic.cloneScanNextMethod(noMoveMask);
            assertTrue(method != 0);
            assertFalse(tried.contains(method));
            tried.add(method);
            // Jendela sama persis: tidak bergerak, tidak dikreditkan,
            // walau swipe terkirim dan grid menetap.
            if (CloneLogic.cloneScanNoNewCredited(false, true, 900L,
                    false,
                    CloneLogic.cloneScanMethodsExhausted(
                            noMoveMask | method),
                    knownMore)) {
                noNew++;
            }
            noMoveMask |= method;
            assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                    true, noNew, false, false,
                    CloneLogic.cloneScanMethodsExhausted(noMoveMask)
                            && !knownMore));
        }
        assertEquals(CloneLogic.cloneScanSwipeMethodOrder().length,
                tried.size());
        assertTrue(tried.contains(CloneLogic.SCAN_METHOD_SEMANTIC));
        assertTrue(tried.contains(
                CloneLogic.SCAN_METHOD_ORIGINAL_CENTER));
        assertEquals(0, noNew);
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, false, true, journey, true, false, false,
                false));
        // Metode berikutnya akhirnya menggerakkan jendela dan
        // mengumpulkan 19-23 secara kontinu: union lengkap dan
        // exact sole addition 23, tanpa membuat ulang/ekstra.
        TreeSet<Integer> movedWindow = new TreeSet<>();
        for (int n = 15; n <= 23; n++) movedWindow.add(n);
        assertTrue(CloneLogic.cloneScanWindowContinuous(
                upToExcept(18), movedWindow));
        journey.addAll(movedWindow);
        assertEquals(upToExcept(23), journey);
        assertFalse(!journey.containsAll(baseline));
        // Gerak tanpa nomor baru dikreditkan; bawah sesudah empat
        // bacaan bergerak no-new adalah lengkap.
        for (int i = 0; i < 4; i++) {
            assertTrue(CloneLogic.cloneScanNoNewCredited(
                    false, true, 900L, true, false, false));
            noNew++;
        }
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, noNew, false, false));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false,
                false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(baseline, true,
                        journey, 23));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, true, baseline, journey, 23));
        // Susut manual sejati 10->5: perjalanan bergerak turun,
        // lalu semua metode berbeda habis di jendela bawah yang
        // sama. Itu bawah sejati dan inventory menyusut apa adanya.
        TreeSet<Integer> shrunk = upToExcept(5);
        int shrinkMask = 0;
        while (!CloneLogic.cloneScanMethodsExhausted(shrinkMask)) {
            shrinkMask |= CloneLogic.cloneScanNextMethod(shrinkMask);
        }
        assertTrue(CloneLogic.cloneScanNoNewCredited(
                false, true, 900L, true, false, false));
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, 4, false, false, true, false));
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 1, false, false, true, false));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, shrunk, true, false, false,
                false));
        assertEquals(5, CloneLogic.highest(shrunk));
        assertTrue(CloneLogic.validateManual(shrunk, 6, 6).ok);
        // Seed saja, lompat, dan ekstra tetap ditolak/mismatch.
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, false, new TreeSet<>(), true, false,
                false, false));
        TreeSet<Integer> jumped = new TreeSet<>();
        for (int n = 20; n <= 23; n++) jumped.add(n);
        assertFalse(CloneLogic.cloneScanWindowContinuous(
                upToExcept(18), jumped));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(baseline, true,
                        upToExcept(24), 23));
    }

    @Test
    public void repeatedScrollJourneyToFortyNeverStopsEarly() {
        // Pola umum pemakaian ke depan, bukan hardcode 40: grid
        // panjang ditempuh banyak jendela tumpang tindih. Di tiap
        // jendela, dua metode pertama diterima sistem tetapi tidak
        // menggerakkan grid; itu tidak boleh menjadi no-new/bawah
        // dan tidak boleh menghilangkan nomor tengah/tepi.
        for (int count : new int[]{23, 40, 41, 64}) {
            int windowSize = 18;
            int step = 7;
            int maxStart = Math.max(0, count - windowSize);
            TreeSet<Integer> journey = new TreeSet<>();
            TreeSet<Integer> previous = null;
            int noNew = 0;
            for (int start = 0; ; start = Math.min(maxStart,
                    start + step)) {
                TreeSet<Integer> window = new TreeSet<>();
                if (start == 0) window.add(0);
                for (int n = Math.max(1, start);
                     n <= Math.min(count, start + windowSize); n++) {
                    window.add(n);
                }
                if (previous != null) {
                    assertTrue(CloneLogic.cloneScanWindowContinuous(
                            previous, window));
                }
                int before = journey.size();
                for (Integer n : window) {
                    if (n > 0) journey.add(n);
                }
                boolean grew = journey.size() != before;
                if (grew) noNew = 0;
                boolean atBottom = start == maxStart;
                if (!atBottom) {
                    // Jendela sama berulang dari metode gagal bukan
                    // bawah, walau baseline tidak diketahui.
                    int mask = 0;
                    for (int i = 0; i < 2; i++) {
                        int method = CloneLogic.cloneScanNextMethod(mask);
                        assertFalse(CloneLogic.cloneScanNoNewCredited(
                                false, true, 900L, false, false,
                                false));
                        mask |= method;
                    }
                    assertFalse(CloneLogic
                            .cloneScanOriginalBottomProof(
                                    true, noNew, false, false,
                                    CloneLogic
                                            .cloneScanMethodsExhausted(
                                                    mask)));
                    assertTrue(journey.size() < count);
                }
                previous = window;
                if (atBottom) break;
            }
            assertEquals(upToExcept(count), journey);
            // Di bawah sejati, gerak overscroll tanpa nomor baru
            // empat bacaan menyelesaikan; tidak ada nomor tengah
            // atau tepi yang hilang dari union perjalanan.
            for (int i = 0; i < 4; i++) {
                assertTrue(CloneLogic.cloneScanNoNewCredited(
                        false, true, 900L, true, false, false));
                noNew++;
            }
            assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                    true, noNew, false, false));
            assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                    true, true, true, journey, true, false, false,
                    false));
            assertEquals(count, CloneLogic.highest(journey));
        }
    }

    @Test
    public void manualAlreadyExistingIsRejected() {
        // Tertinggi 18, manual 18-18: sudah ada.
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(18), 18, 18);
        assertFalse(check.ok);
        assertTrue(check.message.contains("sudah ada"));
        assertSuggestion(check, 19, 19);
    }

    @Test
    public void manualCoveringGapBelowHighestIsRejectedNotFilled() {
        // Tertinggi 18, 17 bolong, manual 17-18: bolong dicatat saja.
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(18, 17), 17, 18);
        assertFalse(check.ok);
        assertEquals(2, check.targetCount);
        assertSuggestion(check, 19, 20);
        assertTrue(check.message.contains("bolong"));
    }

    // ---------------------------------------------------------- manual lain

    @Test
    public void manualRangeExactlyNextMultiIsOk() {
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(16), 17, 20);
        assertTrue(check.ok);
        assertEquals(4, check.targetCount);
    }

    @Test
    public void manualFromScratchIsOk() {
        assertTrue(CloneLogic.validateManual(set(), 1, 3).ok);
        assertTrue(CloneLogic.validateManual(null, 1, 1).ok);
        assertTrue(CloneLogic.validateManual(set(), 1, CloneLogic.AUTO_MAX).ok);
    }

    @Test
    public void manualJumpFromScratchSuggestsFromOne() {
        CloneLogic.ManualCheck check = CloneLogic.validateManual(set(), 2, 4);
        assertFalse(check.ok);
        assertSuggestion(check, 1, 3);
    }

    @Test
    public void manualJumpMultiKeepsCount() {
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(10), 15, 18);
        assertFalse(check.ok);
        assertSuggestion(check, 11, 14);
    }

    @Test
    public void manualPartiallyExistingAndPartiallyFutureIsRejected() {
        // Tertinggi 18, manual 18-20: 18 sudah ada, saran jumlah sama 19-21.
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(18), 18, 20);
        assertFalse(check.ok);
        assertSuggestion(check, 19, 21);
    }

    @Test
    public void manualOnlyGapsBelowHighestIsRejected() {
        // Ada {18} saja; manual 16-17 keduanya bolong di bawah tertinggi.
        CloneLogic.ManualCheck check = CloneLogic.validateManual(set(18), 16, 17);
        assertFalse(check.ok);
        assertSuggestion(check, 19, 20);
        assertTrue(check.message.contains("bolong"));
    }

    @Test
    public void manualAllExistingMultiIsRejected() {
        CloneLogic.ManualCheck check =
                CloneLogic.validateManual(upToExcept(20), 15, 17);
        assertFalse(check.ok);
        assertSuggestion(check, 21, 23);
    }

    @Test
    public void manualAtUpperBound() {
        assertTrue(CloneLogic.validateManual(upToExcept(39), 40, 40).ok);
        // Sudah penuh sampai 40: tidak ada saran jumlah sama yang muat.
        CloneLogic.ManualCheck full =
                CloneLogic.validateManual(upToExcept(40), 40, 40);
        assertFalse(full.ok);
        assertNoSuggestion(full);
        // Tertinggi 39 (38 bolong), manual 38-40: saran 40-42 tidak muat.
        CloneLogic.ManualCheck noRoom =
                CloneLogic.validateManual(upToExcept(39, 38), 38, 40);
        assertFalse(noRoom.ok);
        assertNoSuggestion(noRoom);
        // Lompat ke 40 dari tertinggi 38: saran 39-39 muat.
        CloneLogic.ManualCheck jump =
                CloneLogic.validateManual(upToExcept(38), 40, 40);
        assertFalse(jump.ok);
        assertSuggestion(jump, 39, 39);
    }

    @Test
    public void manualInvalidRangesAreRejectedWithoutSuggestion() {
        assertFalse(CloneLogic.validateManual(set(), 0, 1).ok);
        assertNoSuggestion(CloneLogic.validateManual(set(), 0, 1));
        assertFalse(CloneLogic.validateManual(set(), 1, 41).ok);
        assertNoSuggestion(CloneLogic.validateManual(set(), 39, 41));
        assertFalse(CloneLogic.validateManual(set(), -3, -1).ok);
        CloneLogic.ManualCheck reversed =
                CloneLogic.validateManual(upToExcept(16), 18, 17);
        assertFalse(reversed.ok);
        assertEquals(0, reversed.targetCount);
        assertNoSuggestion(reversed);
    }

    @Test
    public void manualSuggestionNeverExceedsAutoMaxNorChangesCount() {
        for (int highest = 0; highest <= CloneLogic.AUTO_MAX; highest++) {
            TreeSet<Integer> existing = upToExcept(highest);
            for (int start = 1; start <= CloneLogic.AUTO_MAX; start++) {
                for (int end = start; end <= CloneLogic.AUTO_MAX; end++) {
                    CloneLogic.ManualCheck check =
                            CloneLogic.validateManual(existing, start, end);
                    assertEquals(end - start + 1, check.targetCount);
                    if (check.ok) {
                        assertEquals(highest + 1, start);
                    }
                    if (check.suggestedStart >= 1) {
                        assertTrue(check.suggestedEnd <= CloneLogic.AUTO_MAX);
                        assertEquals(check.targetCount,
                                check.suggestedEnd - check.suggestedStart + 1);
                        if (!check.ok) {
                            // Saran selalu mulai tepat di nomor berikutnya.
                            assertEquals(highest + 1, check.suggestedStart);
                        }
                    } else {
                        assertEquals(-1, check.suggestedEnd);
                        assertFalse(check.ok);
                    }
                    assertFalse(check.message.isEmpty());
                }
            }
        }
    }

    @Test
    public void manualWithGapsNeverOkUnlessStartIsNext() {
        TreeSet<Integer> existing = set(1, 3, 5, 18);
        for (int start = 1; start <= 18; start++) {
            assertFalse("start=" + start,
                    CloneLogic.validateManual(existing, start, start).ok);
        }
        assertTrue(CloneLogic.validateManual(existing, 19, 19).ok);
    }

    // ---------------------------------------------------------- celah/next

    @Test
    public void highestNextAndGaps() {
        assertEquals(0, CloneLogic.highest(set()));
        assertEquals(0, CloneLogic.highest(null));
        assertEquals(1, CloneLogic.nextNumber(set()));
        assertEquals(18, CloneLogic.highest(set(1, 3, 18)));
        // Bolong tidak diisi: berikutnya tertinggi + 1.
        assertEquals(19, CloneLogic.nextNumber(set(1, 3, 18)));
        assertEquals(set(2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17),
                CloneLogic.gaps(set(1, 3, 18)));
        assertEquals(set(), CloneLogic.gaps(upToExcept(40)));
        assertEquals(set(), CloneLogic.gaps(set()));
        assertEquals(set(1, 2), CloneLogic.gaps(set(3)));
        // Penuh: berikutnya melewati batas, pemanggil yang menolak.
        assertEquals(41, CloneLogic.nextNumber(upToExcept(40)));
        // Input tidak diubah dan nilai kotor diabaikan.
        TreeSet<Integer> dirty = set(0, -2, 5);
        assertEquals(5, CloneLogic.highest(dirty));
        assertEquals(set(1, 2, 3, 4), CloneLogic.gaps(dirty));
        assertEquals(set(0, -2, 5), dirty);
    }

    @Test
    public void rangeTextFormatsRuns() {
        assertEquals("belum ada nomor", CloneLogic.rangeText(set()));
        assertEquals("belum ada nomor", CloneLogic.rangeText(null));
        assertEquals("5", CloneLogic.rangeText(set(5)));
        assertEquals("1–3, 5, 7–9",
                CloneLogic.rangeText(set(9, 1, 2, 3, 5, 7, 8)));
        assertEquals("1–40", CloneLogic.rangeText(upToExcept(40)));
        assertEquals("17", CloneLogic.rangeText(CloneLogic.gaps(
                upToExcept(18, 17))));
    }

    // ------------------------------------------------- rentang exact Job1

    @Test
    public void job1SuggestionSetsSingleNextAndRejectsStaleSnapshot() {
        TreeSet<Integer> existing = upToExcept(9);
        assertEquals(10, CloneLogic.suggestedSingleNext(existing, true));
        assertEquals(-1, CloneLogic.suggestedSingleNext(existing, false));
        assertEquals(-1, CloneLogic.suggestedSingleNext(upToExcept(40), true));
        assertTrue(CloneLogic.suggestionStillFresh(existing, true, 10, 10));
        // Snapshot berubah sesudah saran tampil: 10 sudah ada, jangan pakai.
        assertFalse(CloneLogic.suggestionStillFresh(
                upToExcept(10), true, 10, 10));
        assertFalse(CloneLogic.suggestionStillFresh(existing, false, 10, 10));
    }

    @Test
    public void job1SuggestionIsModeAwareAndNeverWidensAutoEnd() {
        TreeSet<Integer> existing = upToExcept(3);
        // Manual menjaga jumlah: 1–5 (5) -> 4–8.
        assertEquals(4, CloneLogic.suggestedJob1Range(
                true, existing, true, 1, 5)[0]);
        assertEquals(8, CloneLogic.suggestedJob1Range(
                true, existing, true, 1, 5)[1]);
        // Otomatis menjaga Sampai: 1–9 -> 4–9, bukan 4–12/4–40.
        assertEquals(4, CloneLogic.suggestedJob1Range(
                false, existing, true, 1, 9)[0]);
        assertEquals(9, CloneLogic.suggestedJob1Range(
                false, existing, true, 1, 9)[1]);
        // Default migrasi 1–1 sesudah tertinggi 9 -> saran 10–10.
        assertEquals(10, CloneLogic.suggestedJob1Range(
                false, upToExcept(9), true, 1, 1)[0]);
        assertEquals(10, CloneLogic.suggestedJob1Range(
                false, upToExcept(9), true, 1, 1)[1]);
        // Rentang valid multi tidak ditawari saran tunggal pengecil.
        assertNull(CloneLogic.suggestedJob1Range(
                false, existing, true, 4, 9));
        assertEquals(4, CloneLogic.suggestedJob1Range(
                false, existing, true, 4, 4)[0]);
    }

    @Test
    public void job1SuggestionSnapshotExpiresAfterThirtyMinutes() {
        long now = 1_000_000_000L;
        assertTrue(CloneLogic.suggestionSnapshotFresh(
                true, now - 30L * 60L * 1000L, now));
        assertFalse(CloneLogic.suggestionSnapshotFresh(
                true, now - 30L * 60L * 1000L - 1L, now));
        assertFalse(CloneLogic.suggestionSnapshotFresh(false, now, now));
        assertFalse(CloneLogic.suggestionSnapshotFresh(true, 0L, now));
    }

    @Test
    public void job1TargetGuardBlocksOutsidePendingAndVerifyOnly() {
        assertTrue(CloneLogic.job1TargetAllowed(4, 4, 4, false, false));
        assertFalse(CloneLogic.job1TargetAllowed(5, 4, 4, false, false));
        assertFalse(CloneLogic.job1TargetAllowed(3, 4, 9, false, false));
        assertFalse(CloneLogic.job1TargetAllowed(4, 4, 4, true, false));
        assertFalse(CloneLogic.job1TargetAllowed(4, 4, 4, false, true));
    }

    @Test
    public void job1StartLabelAndConfirmationUseExactRangeCount() {
        assertEquals("妻 Mulai otomatis 10–10 (1 clone), anata",
                CloneLogic.job1StartLabel(false, 10, 10));
        assertEquals("妻 Mulai manual 4–9 (6 clone), anata",
                CloneLogic.job1StartLabel(true, 4, 9));
        assertFalse(CloneLogic.job1StartNeedsConfirmation(10, 10));
        assertTrue(CloneLogic.job1StartNeedsConfirmation(4, 9));
        assertEquals(0, CloneLogic.job1RangeCount(9, 4));
        assertEquals(0, CloneLogic.job1RangeCount(1, 41));
    }

    @Test
    public void job1ContinuationStopsExactlyAtEnd() {
        // 4–4 hanya satu: sesudah 4 ada, selesai, bukan lanjut ke 5.
        assertEquals(4, CloneLogic.job1Continuation(upToExcept(3), 4, 4));
        assertEquals(0, CloneLogic.job1Continuation(upToExcept(4), 4, 4));
        // Rentang multi maju satu per satu dan berhenti tepat di Sampai.
        assertEquals(5, CloneLogic.job1Continuation(upToExcept(4), 4, 6));
        assertEquals(6, CloneLogic.job1Continuation(upToExcept(5), 4, 6));
        assertEquals(0, CloneLogic.job1Continuation(upToExcept(6), 4, 6));
        // Semua target sudah ada berarti selesai tanpa clone lain;
        // bolong/lompat tidak aman.
        assertEquals(0, CloneLogic.job1Continuation(upToExcept(9), 4, 9));
        assertEquals(-1, CloneLogic.job1Continuation(
                upToExcept(9, 7), 7, 9));
        assertEquals(-1, CloneLogic.job1Continuation(upToExcept(3), 5, 5));
    }

    @Test
    public void autoPartialRangeContinuesToSameEndWithoutSameCountSuggestion() {
        // Audit akhir: existing 1–11, otomatis 10–12 harus lanjut ke 12
        // saja, bukan waiting saran jumlah-sama 12–14 melewati Sampai.
        assertEquals(12, CloneLogic.job1Continuation(
                upToExcept(11), 10, 12));
        assertEquals(0, CloneLogic.job1Continuation(
                upToExcept(12), 10, 12));
    }

    @Test
    public void scanGridProvenRequiresAddAndCloneEvidence() {
        assertTrue(CloneLogic.scanGridProven(true, true, true, false));
        assertTrue(CloneLogic.scanGridProven(true, false, true, true));
        assertTrue(CloneLogic.scanGridProven(false, true, true, true));
        // Header/tab lain stabil tanpa FAB/basic/nomor/search bukan grid.
        assertFalse(CloneLogic.scanGridProven(false, false, false, false));
        assertFalse(CloneLogic.scanGridProven(true, true, false, true));
        assertFalse(CloneLogic.scanGridProven(false, false, true, true));
        assertFalse(CloneLogic.scanGridProven(true, false, true, false));
    }

    // ---------------------------------------------------------- label

    @Test
    public void basicLabelIsExact() {
        assertTrue(CloneLogic.isBasicLabel("VMOSCloud"));
        assertTrue(CloneLogic.isBasicLabel("  VMOSCloud  "));
        assertFalse(CloneLogic.isBasicLabel("VMOSCloud1"));
        assertFalse(CloneLogic.isBasicLabel("VMOSCloud (basic)"));
        assertFalse(CloneLogic.isBasicLabel("vmoscloud"));
        assertFalse(CloneLogic.isBasicLabel("xVMOSCloud"));
        assertFalse(CloneLogic.isBasicLabel(""));
        assertFalse(CloneLogic.isBasicLabel(null));
    }

    @Test
    public void parseCloneNumberIsExact() {
        assertEquals(Integer.valueOf(1), CloneLogic.parseCloneNumber("VMOSCloud1"));
        assertEquals(Integer.valueOf(10), CloneLogic.parseCloneNumber("VMOSCloud10"));
        assertEquals(Integer.valueOf(40), CloneLogic.parseCloneNumber("VMOSCloud40"));
        assertEquals(Integer.valueOf(7), CloneLogic.parseCloneNumber(" VMOSCloud7 "));
        // Di atas batas tetap terbaca jujur; validasi yang membatasi target.
        assertEquals(Integer.valueOf(41), CloneLogic.parseCloneNumber("VMOSCloud41"));
        assertNull(CloneLogic.parseCloneNumber("VMOSCloud"));
        assertNull(CloneLogic.parseCloneNumber("VMOSCloud0"));
        assertNull(CloneLogic.parseCloneNumber("VMOSCloud03"));
        assertNull(CloneLogic.parseCloneNumber("VMOSCloud 3"));
        assertNull(CloneLogic.parseCloneNumber("xVMOSCloud3"));
        assertNull(CloneLogic.parseCloneNumber("VMOSCloud3x"));
        assertNull(CloneLogic.parseCloneNumber("VMOSCloud3 clone"));
        assertNull(CloneLogic.parseCloneNumber("vmoscloud3"));
        assertNull(CloneLogic.parseCloneNumber("VMOSCloud9999999999"));
        assertNull(CloneLogic.parseCloneNumber(""));
        assertNull(CloneLogic.parseCloneNumber(null));
    }

    // ---------------------------------------------------------- email

    @Test
    public void validEmailFollowsDocumentRule() {
        assertTrue(CloneLogic.validEmail("joshua@gmail.com"));
        assertTrue(CloneLogic.validEmail("a.b+tag@sub.domain.com"));
        assertTrue(CloneLogic.validEmail("A@B.COM"));
        assertTrue(CloneLogic.validEmail("a@b.Com"));
        assertTrue(CloneLogic.validEmail("joshua@gmail.co"));
        assertTrue(CloneLogic.validEmail("joshua@gmail.comx"));
        assertFalse(CloneLogic.validEmail("joshua.gmail.com"));
        assertFalse(CloneLogic.validEmail("@gmail.com"));
        assertFalse(CloneLogic.validEmail("joshua@.com"));
        assertFalse(CloneLogic.validEmail("joshua@com"));
        assertFalse(CloneLogic.validEmail("a@b@c.com"));
        assertFalse(CloneLogic.validEmail("a b@c.com"));
        assertTrue(CloneLogic.validEmail(" a@c.com "));
        assertFalse(CloneLogic.validEmail("a@-c.com"));
        assertFalse(CloneLogic.validEmail("a@c..com"));
        assertFalse(CloneLogic.validEmail(".a@c.com"));
        assertFalse(CloneLogic.validEmail(""));
        assertFalse(CloneLogic.validEmail(null));
    }

    @Test
    public void emailInputReplacementOnlyForNonEmptyInvalidText() {
        assertEquals("a@c.com",
                CloneLogic.normalizedEmailInput("  a@c.com  "));
        assertEquals("", CloneLogic.normalizedEmailInput("   "));
        assertEquals("", CloneLogic.normalizedEmailInput(null));

        assertTrue(CloneLogic.emailInputNeedsReplacement(
                "teks clipboard panjang yang bukan email"));
        assertTrue(CloneLogic.emailInputNeedsReplacement(" a@b "));
        assertFalse(CloneLogic.emailInputNeedsReplacement("a@c.com"));
        assertFalse(CloneLogic.emailInputNeedsReplacement("  a@c.com  "));
        assertFalse(CloneLogic.emailInputNeedsReplacement(""));
        assertFalse(CloneLogic.emailInputNeedsReplacement("   "));
        assertFalse(CloneLogic.emailInputNeedsReplacement(null));
    }

    @Test
    public void emailViewIdsAreStableAndDistinctPerNumber() {
        assertEquals(CloneLogic.emailFieldViewId(13),
                CloneLogic.emailFieldViewId(13));
        assertEquals(CloneLogic.emailClearViewId(13),
                CloneLogic.emailClearViewId(13));
        assertTrue(CloneLogic.emailFieldViewId(13)
                != CloneLogic.emailFieldViewId(14));
        assertTrue(CloneLogic.emailClearViewId(13)
                != CloneLogic.emailClearViewId(14));
        assertTrue(CloneLogic.emailFieldViewId(13)
                != CloneLogic.emailClearViewId(13));
        assertTrue(CloneLogic.bulkEmailViewId()
                != CloneLogic.emailFieldViewId(13));
        assertTrue(CloneLogic.bulkEmailViewId()
                != CloneLogic.emailClearViewId(13));
    }

    @Test
    public void maskEmailNeverRevealsFull() {
        assertEquals("j***@gmail.com", CloneLogic.maskEmail("joshua@gmail.com"));
        assertEquals("***@gmail.com", CloneLogic.maskEmail("j@gmail.com"));
        assertEquals("***", CloneLogic.maskEmail("bukan-email"));
        assertEquals("***", CloneLogic.maskEmail("@gmail.com"));
        assertEquals("", CloneLogic.maskEmail(""));
        assertEquals("", CloneLogic.maskEmail(null));
        assertFalse(CloneLogic.maskEmail("joshua@gmail.com")
                .contains("joshua"));
    }

    // ---------------------------------------------------------- bulk email

    @Test
    public void bulkLinesKeepBlankPositions() {
        assertEquals(Arrays.asList("a@x.com", "", "c@x.com"),
                CloneLogic.bulkEmailLines("a@x.com\n\nc@x.com"));
        assertEquals(Arrays.asList("", "b@x.com"),
                CloneLogic.bulkEmailLines("\nb@x.com"));
        // Enter di ekor bukan baris tambahan.
        assertEquals(Arrays.asList("a@x.com", "b@x.com"),
                CloneLogic.bulkEmailLines("a@x.com\nb@x.com\n\n"));
        assertEquals(Arrays.asList("a@x.com", "", "c@x.com"),
                CloneLogic.bulkEmailLines(" a@x.com \r\n\r\nc@x.com\r\n"));
        assertTrue(CloneLogic.bulkEmailLines("").isEmpty());
        assertTrue(CloneLogic.bulkEmailLines(null).isEmpty());
        assertTrue(CloneLogic.bulkEmailLines("\n\n").isEmpty());
    }

    @Test
    public void bulkMappingDoesNotShiftPairs() {
        LinkedHashMap<Integer, String> map = CloneLogic.mapBulkEmails(
                Arrays.asList(1, 2, 3), "a@x.com\n\nc@x.com");
        assertEquals(3, map.size());
        assertEquals("a@x.com", map.get(1));
        assertEquals("", map.get(2));
        assertEquals("c@x.com", map.get(3));
        // Baris berlebih diabaikan; nomor tanpa baris tidak masuk peta.
        LinkedHashMap<Integer, String> shortMap = CloneLogic.mapBulkEmails(
                Arrays.asList(5, 6, 7), "a@x.com");
        assertEquals(1, shortMap.size());
        assertFalse(shortMap.containsKey(6));
        LinkedHashMap<Integer, String> extra = CloneLogic.mapBulkEmails(
                Arrays.asList(5), "a@x.com\nb@x.com");
        assertEquals(1, extra.size());
        assertEquals("a@x.com", extra.get(5));
        assertTrue(CloneLogic.mapBulkEmails(null, "a@x.com").isEmpty());
        assertTrue(CloneLogic.mapBulkEmails(Arrays.asList(1), null).isEmpty());
    }

    @Test
    public void bulkTextReconstructionPreservesBlanks() {
        LinkedHashMap<Integer, String> byNumber = new LinkedHashMap<>();
        byNumber.put(1, "a@x.com");
        byNumber.put(3, "c@x.com");
        // Nomor 2 kosong tetap baris kosong di posisinya, tidak dilewati.
        assertEquals("a@x.com\n\nc@x.com",
                CloneLogic.bulkEmailText(Arrays.asList(1, 2, 3), byNumber));
        // Kosong di ekor dibuang; putaran balik memetakan pasangan sama.
        assertEquals("a@x.com",
                CloneLogic.bulkEmailText(Arrays.asList(1, 2), byNumber));
        String text = CloneLogic.bulkEmailText(
                Arrays.asList(1, 2, 3), byNumber);
        LinkedHashMap<Integer, String> roundTrip = CloneLogic.mapBulkEmails(
                Arrays.asList(1, 2, 3), text);
        assertEquals("a@x.com", roundTrip.get(1));
        assertEquals("", roundTrip.get(2));
        assertEquals("c@x.com", roundTrip.get(3));
        assertEquals("", CloneLogic.bulkEmailText(null, byNumber));
        assertEquals("", CloneLogic.bulkEmailText(Arrays.asList(1), null));
    }

    @Test
    public void manualContinuationAfterPartialSuccess() {
        assertEquals(18, CloneLogic.manualContinuation(upToExcept(17), 17, 20));
        assertEquals(0, CloneLogic.manualContinuation(upToExcept(20), 17, 20));
        assertEquals(-1, CloneLogic.manualContinuation(upToExcept(18, 17), 17, 20));
        assertEquals(-1, CloneLogic.manualContinuation(upToExcept(21, 17, 18, 19, 20), 17, 20));
        assertEquals(17, CloneLogic.manualContinuation(upToExcept(16), 17, 20));
    }

    @Test
    public void pageClassifierRequiresExplicitMarkers() {
        assertEquals(CloneLogic.Page.CLONE_MAIN, CloneLogic.classifyPage(
                true, true, true, false, false, false, false, false, false, false, false));
        assertEquals(CloneLogic.Page.UNKNOWN, CloneLogic.classifyPage(
                true, true, false, false, false, false, false, false, false, false, false));
        assertEquals(CloneLogic.Page.PICK_APP, CloneLogic.classifyPage(
                true, false, false, true, false, false, false, false, false, false, false));
        assertEquals(CloneLogic.Page.RENAME_CLONE, CloneLogic.classifyPage(
                true, false, false, false, true, false, false, false, false, false, false));
        assertEquals(CloneLogic.Page.LOGIN_EMAIL, CloneLogic.classifyPage(
                false, false, false, false, false, true, true, false, false, false, true));
        assertEquals(CloneLogic.Page.LOGIN_PASSWORD, CloneLogic.classifyPage(
                false, false, false, false, false, false, false, true, true, false, true));
        assertEquals(CloneLogic.Page.VMOS_HOME, CloneLogic.classifyPage(
                false, false, false, false, false, false, false, false, false, true, true));
        assertEquals(CloneLogic.Page.OTHER_APP, CloneLogic.classifyPage(
                false, false, false, false, false, false, false, false, false, false, true));
    }

    @Test
    public void speedPolicyNormalIsV1Baseline() {
        assertEquals(350L, CloneLogic.tickMs(0));
        assertEquals(700L, CloneLogic.tickMs(1));
        assertEquals(1500L, CloneLogic.tickMs(2));
        assertEquals(495L, CloneLogic.scaledDelay(0, 900));
        assertEquals(900L, CloneLogic.scaledDelay(1, 900));
        assertEquals(1800L, CloneLogic.scaledDelay(2, 900));
        assertEquals(48000L, CloneLogic.stageDeadlineMs(0, 30000));
        assertEquals(48000L, CloneLogic.stageDeadlineMs(1, 30000));
        assertEquals(48000L, CloneLogic.stageDeadlineMs(2, 30000));
    }

    @Test
    public void checkOnlyAndScanPhasesIgnoreCreationSpeed() {
        // Cloud 2.0.12: check-only Lambat 35-40 detik karena tick
        // 1500ms dan wait pindai ter-skala 2x. Fase periksa/pindai
        // selalu Cepat; tahap pembuatan tetap mengikuti pilihan.
        assertEquals(0, CloneLogic.timingSpeed(2, true));
        assertEquals(0, CloneLogic.timingSpeed(1, true));
        assertEquals(2, CloneLogic.timingSpeed(2, false));
        assertEquals(1, CloneLogic.timingSpeed(1, false));
        assertEquals(350L, CloneLogic.tickMs(CloneLogic.timingSpeed(2, true)));
        assertEquals(495L, CloneLogic.scaledDelay(
                CloneLogic.timingSpeed(2, true), 900));
        assertEquals(144000L, CloneLogic.stageDeadlineMs(
                CloneLogic.timingSpeed(2, true), 90000));
        // Hold pembuatan/Pause tidak ikut dihapus oleh ritme pindai.
        assertEquals(5000L, CloneLogic.creationStartHoldMs(2, false));
        assertEquals(6000L, CloneLogic.creationBoundaryDelayMs(2, false, 4));
    }

    @Test
    public void activeBarAnchorIsDeterministicOnCloudGeometry() {
        // Cloud 720x1280 density 2: bar 344dp=688px, tinggi 62dp=124px,
        // margin 8dp=16px, y awal v1 180dp=360px.
        int[] anchor = CloneLogic.activeBarAnchor(
                720, 1280, 688, 124, 16, 360);
        assertEquals(16, anchor[0]);
        assertEquals(360, anchor[1]);
        // Layar pendek: seluruh bar tetap di dalam layar.
        int[] clamped = CloneLogic.activeBarAnchor(
                720, 480, 688, 124, 16, 360);
        assertEquals(16, clamped[0]);
        assertEquals(340, clamped[1]);
    }

    @Test
    public void activePanelGeometryAndButtonsStayDeterministic() {
        // Cloud 2.0.13: Pause center (396,422), Berhenti (592,422).
        // Jangkar x=16,y=360 harus menghasilkan bounds persis itu dan
        // clamp tidak boleh right-snap ke x=32.
        int[] clamped = CloneLogic.clampPanelPosition(
                16, 360, 688, 124, 720, 1280);
        assertEquals(16, clamped[0]);
        assertEquals(360, clamped[1]);
        int[] b = CloneLogic.activeBarButtonBounds(16, 360, 688, 2);
        assertEquals(312, b[0]);
        assertEquals(370, b[1]);
        assertEquals(480, b[2]);
        assertEquals(474, b[3]);
        assertEquals(496, b[4]);
        assertEquals(370, b[5]);
        assertEquals(688, b[6]);
        assertEquals(474, b[7]);
        assertEquals(396, (b[0] + b[2]) / 2);
        assertEquals(592, (b[4] + b[6]) / 2);
        assertTrue(CloneLogic.panelGeometryLocked(true));
        assertFalse(CloneLogic.panelGeometryLocked(false));
        // Return avoidance tidak ditunda RUNNING/PAUSED/WAITING.
        assertFalse(CloneLogic.panelReturnDue(true, false, 1000L, 1799L));
        assertTrue(CloneLogic.panelReturnDue(true, false, 1000L, 1800L));
        assertFalse(CloneLogic.panelReturnDue(true, true, 1000L, 5000L));
        assertEquals(10, CloneLogic.EMAIL_LABEL_FIELD_GAP_DP);
    }

    @Test
    public void scanSwipeAvoidsPanelWithoutMovingControls() {
        // Bar cloud y=360..484; swipe lama 998<->384 melewati bar dan
        // avoidance menggesernya. Segmen baru tetap di bawah panel.
        int[] up = CloneLogic.swipeSegmentAvoidingPanel(
                1280, 360, 484, true, 16);
        assertEquals(998, up[0]);
        assertEquals(500, up[1]);
        int[] down = CloneLogic.swipeSegmentAvoidingPanel(
                1280, 360, 484, false, 16);
        assertEquals(500, down[0]);
        assertEquals(998, down[1]);
        // Panel menutupi hampir seluruh koridor: tidak ada segmen aman.
        assertEquals(null, CloneLogic.swipeSegmentAvoidingPanel(
                1280, 360, 980, true, 16));
    }

    @Test
    public void scanCompactPanelClearsExactWaitingCoverAndSemanticExact() {
        // Reproduksi exact cloud 2.0.54: panel waiting/scan
        // [16,160][656,1039] pada 720x1280 menutup koridor
        // kiri/tengah/kanan grid [0,150][720,1098]; segmen aman
        // null untuk semua metode gesture, jadi grid tidak pernah
        // bergerak walau union akhirnya terbaca basic+1-23 dan
        // bawah tetap false.
        for (int x : new int[]{173, 360, 490}) {
            assertTrue(CloneLogic.scanPanelBlocksVerticalGesture(
                    16, 160, 656, 1039, x, 998, 384, 48));
        }
        assertEquals(null, CloneLogic.swipeSegmentAvoidingPanel(
                1280, 160, 1039, true, 16));
        assertEquals(null, CloneLogic.swipeSegmentAvoidingPanel(
                1280, 160, 1039, false, 16));
        // Panel ringkas scan: bar 344dp=688px, tinggi estimasi
        // 130dp=260px, tepi atas tengah. Segmen swipe turun kini
        // utuh di bawah panel dan cukup panjang untuk menggerakkan
        // grid; Pause/Berhenti tetap di bar ini.
        int[] pos = CloneLogic.scanCompactPanelPosition(
                720, 1280, 688, 260, 16);
        assertEquals(16, pos[0]);
        assertEquals(16, pos[1]);
        int panelBottom = pos[1] + 260;
        int[] segment = CloneLogic.swipeSegmentAvoidingPanel(
                1280, panelBottom - 260, panelBottom, true, 16);
        assertEquals(998, segment[0]);
        assertEquals(384, segment[1]);
        assertFalse(CloneLogic.scanPanelBlocksVerticalGesture(
                pos[0], pos[1], pos[0] + 688, panelBottom,
                360, segment[0], segment[1], 16));
        assertTrue(Math.abs(segment[1] - segment[0]) >= 160);
        // Semantik exact: grid recyclerView scrollable [0,150]
        // [720,1098] tetap kandidat walau tertutup panel
        // (visible=false) dan daftar aksi tidak mengekspos scroll.
        assertTrue(CloneLogic.cloneScrollableGridEvidence(
                "com.pengyou.cloneapp:id/recyclerView",
                "android.widget.GridView", true,
                0, 150, 720, 1098, 720, 1280));
        assertTrue(CloneLogic.cloneSemanticGridCandidate(
                true, true, false, true, false));
        assertTrue(CloneLogic.cloneSemanticGridCandidate(
                true, true, false, false, true));
        // Cadangan identitas grid tetap ketat: wajib terlihat dan
        // mengekspos aksi; scrollable sembarangan ditolak.
        assertFalse(CloneLogic.cloneSemanticGridCandidate(
                false, true, false, true, true));
        assertFalse(CloneLogic.cloneSemanticGridCandidate(
                false, true, true, true, false));
        assertTrue(CloneLogic.cloneSemanticGridCandidate(
                false, true, true, false, true));
        assertFalse(CloneLogic.cloneSemanticGridCandidate(
                false, false, true, true, true));
        // Sesudah panel ringkas menggerakkan jendela, perjalanan
        // umum 40/41/64 tetap lengkap tanpa hardcode dan tanpa
        // nomor tengah/tepi hilang; susut/seed/lompat/ekstra
        // dinilai sama seperti fixture perjalanan sebelumnya.
        for (int count : new int[]{40, 41, 64}) {
            TreeSet<Integer> journey = upToExcept(count);
            assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                    true, true, true, journey, true, false, false,
                    false));
            assertEquals(count, CloneLogic.highest(journey));
        }
        TreeSet<Integer> shrunk = upToExcept(5);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, shrunk, true, false, false, false));
        assertEquals(6, CloneLogic.job1Continuation(shrunk, 6, 6));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, false, new TreeSet<>(), true, false,
                false, false));
        TreeSet<Integer> jumped = new TreeSet<>();
        for (int n = 20; n <= 23; n++) jumped.add(n);
        assertFalse(CloneLogic.cloneScanWindowContinuous(
                upToExcept(18), jumped));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, upToExcept(24), 23));
    }

    @Test
    public void locate39And40SharesScanMovementWithoutPrematureNotFound() {
        // Panel expanded yang sama dengan cloud 2.0.54 menutup
        // koridor locate; lease ringkas yang sama membebaskannya,
        // dan semantik grid exact tetap kandidat cadangan.
        for (int x : new int[]{173, 360, 490}) {
            assertTrue(CloneLogic.scanPanelBlocksVerticalGesture(
                    16, 160, 656, 1039, x, 998, 384, 48));
        }
        int[] pos = CloneLogic.scanCompactPanelPosition(
                720, 1280, 688, 260, 16);
        int[] segment = CloneLogic.swipeSegmentAvoidingPanel(
                1280, pos[1], pos[1] + 260, true, 16);
        assertFalse(CloneLogic.scanPanelBlocksVerticalGesture(
                pos[0], pos[1], pos[0] + 688, pos[1] + 260,
                360, segment[0], segment[1], 16));
        assertTrue(CloneLogic.cloneSemanticGridCandidate(
                true, true, false, true, false));

        // Perjalanan locate 40 clone: jendela kontinu dari atas,
        // target 39 dan 40 baru terlihat di jendela bawah dan
        // langsung boleh diketuk dari sel exact-nya tanpa
        // inventory lengkap lebih dulu.
        TreeSet<Integer> snapshot = upToExcept(40);
        TreeSet<Integer> seen = new TreeSet<>();
        int[][] windows = {{1, 18}, {15, 32}, {29, 40}};
        TreeSet<Integer> previous = null;
        for (int[] w : windows) {
            TreeSet<Integer> window = new TreeSet<>();
            for (int n = w[0]; n <= w[1]; n++) window.add(n);
            if (previous != null) {
                assertTrue(CloneLogic.cloneScanWindowContinuous(
                        previous, window));
            }
            previous = window;
            seen.addAll(window);
        }
        assertEquals(snapshot, seen);
        for (int target : new int[]{39, 40}) {
            assertTrue(previous.contains(target));
            // Sel exact target di jendela bawah: label di dalam sel,
            // ketuk ikon di atas label, sel bukan kontainer lebar.
            assertTrue(CloneLogic.exactCloneTapAcceptable(
                    520, 900, 660, 940, 500, 760, 680, 960,
                    590, 860, 720, 1280));
            assertFalse(CloneLogic.cloneLocateKnownMoreMustExist(
                    seen, snapshot, target)
                    && !previous.contains(target));
        }

        // Macet tengah: jendela 15-32 yang sama persis, swipe
        // diterima tetapi tidak bergerak. Metode bergilir semua
        // dicoba, tidak ada bacaan terredit, dan walau semua
        // metode habis target 40 yang diketahui ada tidak pernah
        // disimpulkan tidak ada (waiting parsial, bukan lewati).
        TreeSet<Integer> seenMid = upToExcept(32);
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                seenMid, snapshot, 40));
        int mask = 0;
        int credited = 0;
        java.util.List<Integer> tried = new java.util.ArrayList<>();
        while (!CloneLogic.cloneScanMethodsExhausted(mask)) {
            int method = CloneLogic.cloneScanNextMethod(mask);
            assertFalse(tried.contains(method));
            tried.add(method);
            if (CloneLogic.cloneScanNoNewCredited(false, true, 900L,
                    false,
                    CloneLogic.cloneScanMethodsExhausted(
                            mask | method),
                    true)) {
                credited++;
            }
            mask |= method;
            assertFalse(CloneLogic.cloneLocateBottomProof(
                    true, true, false, true, tried.size(),
                    seenMid.size(), credited,
                    CloneLogic.cloneScanMethodsExhausted(mask),
                    true));
        }
        assertEquals(CloneLogic.cloneScanSwipeMethodOrder().length,
                tried.size());
        assertEquals(0, credited);
        // Metode lain akhirnya menggerakkan jendela ke 29-40:
        // gerak terredit dan target terlihat, bukan bawah palsu.
        assertTrue(CloneLogic.cloneScanNoNewCredited(
                false, true, 900L, true, false, false));
        assertTrue(CloneLogic.cloneScanWindowContinuous(
                upToExcept(32), previous));

        // Tidak ditemukan hanya sesudah semua metode + bawah:
        // snapshot 1-38, target 40 tidak dikenal, perjalanan
        // kontinu mengumpulkan semua yang ada, metode habis di
        // jendela bawah yang sama.
        TreeSet<Integer> seen38 = upToExcept(38);
        assertFalse(CloneLogic.cloneLocateKnownMoreMustExist(
                seen38, upToExcept(38), 40));
        assertTrue(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 12, seen38.size(), 4,
                false, false));
        // Tanpa jangkar atas/konteks, lompat, atau metode belum
        // habis dan bacaan terredit kurang: belum bawah.
        assertFalse(CloneLogic.cloneLocateBottomProof(
                false, true, false, true, 12, 38, 0, true, false));
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, false, false, true, 12, 38, 0, true, false));
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, true, true, true, 12, 38, 0, true, false));
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 12, 38, 3, false, false));
        assertTrue(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 12, 38, 4, false, false));
        // Penjaga lama: banyak nomor tanpa perubahan signature
        // sama sekali bukan perjalanan penuh.
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, true, false, false, 5, 20, 0, true, false));

        // Target tepi bawah digulir masuk penuh, bukan diketuk
        // dari geometri tepi dan bukan langsung waiting; target
        // normal tidak digulir.
        assertEquals(1, CloneLogic.cloneLocateEdgeScrollDirection(
                1180, 1210, 1280));
        assertEquals(1, CloneLogic.cloneLocateEdgeScrollDirection(
                1100, 1300, 1280));
        assertEquals(0, CloneLogic.cloneLocateEdgeScrollDirection(
                940, 960, 1280));
        assertEquals(0, CloneLogic.cloneLocateEdgeScrollDirection(
                940, 960, 0));
        assertFalse(CloneLogic.exactCloneTapAcceptable(
                520, 1140, 660, 1180, 500, 1000, 680, 1210,
                590, 1100, 720, 1280));

        // Umum tanpa hardcode jumlah: sedikit/banyak sama.
        for (int count : new int[]{0, 1, 3, 14, 23, 40, 41, 64}) {
            TreeSet<Integer> all = upToExcept(count);
            assertFalse(CloneLogic.cloneLocateKnownMoreMustExist(
                    all, all, count + 1));
            assertTrue(CloneLogic.cloneLocateBottomProof(
                    true, true, false, count > 12, count,
                    all.size(), 4, false, false));
            assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                    upToExcept(Math.max(0, count - 1)), all, count)
                    == (count > 0));
        }
    }

    @Test
    public void cloud255BottomSemanticRejectedCompletesUnionRetained() {
        // Reproduksi exact cloud 2.0.55: panel ringkas, grid
        // bergerak visual ke jendela bawah 15-23 (tanpa 24), lalu
        // kembali basic+1-18; log incomplete down "swipe ditolak"
        // parsial 1-18, hilang 19-22 dari pass, incomplete return
        // top parsial 1-23, atas=false bawah=false lompat=false,
        // target terbukti. Akar: semantik exact false di tepi
        // bawah diperlakukan dispatch ditolak, bukan bukti
        // tidak-bergerak, sehingga scan restart dan bukti atas/
        // bawah terbuang walau union perjalanan sudah lengkap.
        TreeSet<Integer> journey = new TreeSet<>();
        int[][] windows = {{1, 18}, {8, 23}, {15, 23}};
        TreeSet<Integer> previous = null;
        for (int[] w : windows) {
            TreeSet<Integer> window = new TreeSet<>();
            for (int n = w[0]; n <= w[1]; n++) window.add(n);
            if (previous != null) {
                assertTrue(CloneLogic.cloneScanWindowContinuous(
                        previous, window));
            }
            previous = window;
            journey.addAll(window);
        }
        assertEquals(upToExcept(23), journey);
        assertFalse(journey.contains(24));

        // Di jendela bawah yang sama: metode gesture diterima
        // sistem tetapi tidak bergerak (mask), semantik exact
        // ditolak di tepi (mask sebagai tidak-bergerak). Gesture
        // ditolak tidak pernah dimask.
        int mask = 0;
        for (int method : CloneLogic.cloneScanSwipeMethodOrder()) {
            if (method == CloneLogic.SCAN_METHOD_SEMANTIC) {
                mask = CloneLogic.cloneScanDispatchNoMoveMask(
                        mask, method, false);
            } else {
                assertEquals(mask,
                        CloneLogic.cloneScanDispatchNoMoveMask(
                                mask, method, false));
                mask |= method;
            }
            assertEquals(mask,
                    CloneLogic.cloneScanDispatchNoMoveMask(
                            mask, method, true));
        }
        assertTrue(CloneLogic.cloneScanMethodsExhausted(mask));
        // Baseline 1-22 sudah terkumpul di union: bawah terbukti
        // tanpa restart/return-top, union adalah inventory, dan
        // 23 exact sole addition tanpa 24/ekstra.
        boolean knownMore = !journey.containsAll(upToExcept(22));
        assertFalse(knownMore);
        assertTrue(CloneLogic.cloneScanNoNewCredited(
                false, true, 900L, true, false, knownMore));
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, 4, false, false, true, false));
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 1, false, false, true, false));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false,
                false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, journey, 23));

        // Macet tengah tetap parsial: union baru 1-18, baseline
        // 1-22 belum terkumpul, semua metode habis termasuk
        // semantik ditolak tidak menjadi bawah/inventory.
        TreeSet<Integer> stuck = upToExcept(18);
        boolean stuckKnownMore = !stuck.containsAll(upToExcept(22));
        assertTrue(stuckKnownMore);
        assertFalse(CloneLogic.cloneScanNoNewCredited(
                false, true, 900L, false, true, stuckKnownMore));
        // Bacaan no-new tidak terredit (knownMore), jadi hitungan
        // tetap 0 dan metode habis tidak membuka bawah.
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 0, false, false, !stuckKnownMore));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, false, true, stuck, true, false, false,
                false));

        // Restart adalah perjalanan segar; union lama hanya bukti
        // teramati. Gerak naik + semua metode habis di tengah
        // bukan jangkar atas (akar cloud 2.0.57/58).
        TreeSet<Integer> retained = new TreeSet<>(journey);
        retained.addAll(upToExcept(18));
        assertEquals(upToExcept(23), retained);
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 1, 1, false, false, true, true));
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 1, 1, false, false, true, true,
                true));
        // Tanpa gerak naik, jendela bawah macet bukan atas.
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 1, 1, false, false, true, false));
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                false, false, 1, 1, false, false, true, true));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, retained, true, false, false,
                false));
    }

    @Test
    public void cloud262OverlayGestureLeasePassthrough() {
        // Cloud 2.0.62: naik basic benar, turun original 380ms
        // dan semua metode termasuk koridor kanan tidak bergerak,
        // pass basic+1-18, mask 1994, waiting, 23 pure, 24 absent.
        // Window ringkas exact WRAP_CONTENT, gravity TOP|START,
        // TYPE_APPLICATION_OVERLAY, flags awal original/current
        // NOT_FOCUSABLE|LAYOUT_IN_SCREEN (264), tanpa
        // NOT_TOUCHABLE: panel tetap window touchable selama
        // dispatch. Lease gesture wajib mengubahnya sesaat.
        int originalFlags = CloneLogic.OVERLAY_FLAG_NOT_FOCUSABLE
                | CloneLogic.OVERLAY_FLAG_LAYOUT_IN_SCREEN;
        assertEquals(264, originalFlags);
        assertFalse(CloneLogic.scanGestureOverlayPassthroughActive(
                true, true, originalFlags));
        int inFlight = CloneLogic.scanGestureOverlayFlags(
                originalFlags | CloneLogic.OVERLAY_FLAG_NOT_TOUCH_MODAL,
                true);
        assertTrue(CloneLogic.scanGestureOverlayPassthroughActive(
                true, true, inFlight));
        assertFalse(CloneLogic.scanGestureOverlayPassthroughActive(
                false, true, inFlight));
        assertFalse(CloneLogic.scanGestureOverlayControlsRestored(
                true, inFlight));
        int restored = CloneLogic.scanGestureOverlayFlags(inFlight, false);
        assertTrue(CloneLogic.scanGestureOverlayControlsRestored(
                false, restored));
        assertEquals(originalFlags, restored);
        // Pola keputusan tidak berubah: basic -> union turun ->
        // bawah -> exact sole; locate 39/40 known-more tetap
        // parsial bila belum terkumpul, bukan not-found.
        TreeSet<Integer> union = upToExcept(40);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, union, true, false, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, union, 40));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), union, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), union, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
    }

    @Test
    public void cloud256LeaseGateSemanticTriStateAndExactTopEdge() {
        // Reproduksi exact cloud 2.0.56: waiting penuh
        // [16,160][656,1039], ADB tap 336,631 diterima, lalu
        // anchor atas basic+1-18 dan semua metode naik tidak
        // bergerak; waiting 1-23, 23 murni, 24 belum ada.
        // Permintaan lease bukan bukti lease aktif. Sentuhan,
        // pesan waiting, layout belum selesai, posisi home lama,
        // atau bounds kartu waiting masing-masing menahan
        // dispatch/mask; sesudah batas hold, parsial waiting.
        assertFalse(CloneLogic.scanCompactLeaseActive(
                true, true, true, true, true, true, false,
                true, true));
        assertFalse(CloneLogic.scanCompactLeaseActive(
                true, false, false, true, true, true, false,
                true, true));
        assertFalse(CloneLogic.scanCompactLeaseActive(
                true, true, false, true, true, true, true,
                true, true));
        assertFalse(CloneLogic.scanCompactLeaseActive(
                true, true, false, true, true, true, false,
                false, true));
        assertFalse(CloneLogic.scanCompactLeaseActive(
                true, true, false, true, true, true, false,
                true, false));
        assertFalse(CloneLogic.scanCompactLeaseActive(
                false, true, false, true, true, true, false,
                true, true));
        for (int held = 0; held < 12; held++) {
            assertTrue(CloneLogic.scanCompactLeaseHoldAllowed(
                    false, held));
        }
        assertFalse(CloneLogic.scanCompactLeaseHoldAllowed(
                false, 12));
        // Lease gagal lalu aktif: hanya keadaan lengkap ini yang
        // membuka dispatch/mask/ketuk sel exact.
        assertTrue(CloneLogic.scanCompactLeaseActive(
                true, true, false, true, true, true, false,
                true, true));
        assertFalse(CloneLogic.scanCompactLeaseHoldAllowed(
                true, 0));

        // Semantik tri-state. Hanya node exact ditolak yang
        // dimask/bukti tepi; kandidat cadangan ditolak atau tidak
        // ada kandidat exact (snapshot basi/host belum cocok)
        // tidak dimask dan tidak menjadi ujung.
        assertEquals(CloneLogic.SEMANTIC_DISPATCHED,
                CloneLogic.cloneSemanticScrollOutcome(
                        true, false, false));
        assertEquals(CloneLogic.SEMANTIC_EXACT_REJECTED,
                CloneLogic.cloneSemanticScrollOutcome(
                        false, true, true));
        assertEquals(CloneLogic.SEMANTIC_NO_EXACT_CANDIDATE,
                CloneLogic.cloneSemanticScrollOutcome(
                        false, false, false));
        assertEquals(CloneLogic.SEMANTIC_NO_EXACT_CANDIDATE,
                CloneLogic.cloneSemanticScrollOutcome(
                        false, true, false));
        int mask = 0;
        mask = CloneLogic.cloneScanSemanticNoMoveMask(mask,
                CloneLogic.SEMANTIC_NO_EXACT_CANDIDATE);
        assertEquals(0, mask);
        mask = CloneLogic.cloneScanSemanticNoMoveMask(mask,
                CloneLogic.SEMANTIC_DISPATCHED);
        assertEquals(0, mask);
        mask = CloneLogic.cloneScanSemanticNoMoveMask(mask,
                CloneLogic.SEMANTIC_EXACT_REJECTED);
        assertEquals(CloneLogic.SCAN_METHOD_SEMANTIC, mask);

        // Semua metode naik habis di jendela atas yang sama.
        int exhausted = 0;
        for (int method : CloneLogic.cloneScanSwipeMethodOrder()) {
            exhausted |= method;
        }
        assertTrue(CloneLogic.cloneScanMethodsExhausted(exhausted));
        // Tanpa gerak naik dan tanpa tepi exact: bukan atas
        // (jendela bawah macet dapat tampak sama).
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 1, 1, false, false, true, false,
                false));
        // Semantik exact menolak arah naik: scan mulai persis di
        // tepi atas, jangkar sah walau movedUp=false dan bacaan
        // terredit baru satu. Inilah jalan keluar cloud 2.0.56
        // tanpa restart/incomplete berulang.
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 1, 1, false, false, true, false,
                true));
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                false, false, 1, 1, false, false, true, false,
                true));

        // Jitter bounds bukan gerak, termasuk melewati bucket
        // lama top/16. Set label berubah atau baris bergeser
        // substansial baru gerak.
        String before = "basic@207,1@207,2@207,3@407,4@407";
        String jitter = "basic@222,1@222,2@222,3@422,4@422";
        String shifted = "basic@267,1@267,2@267,3@467,4@467";
        String nextWindow = "basic@207,3@207,4@207,5@407,6@407";
        assertFalse(CloneLogic.cloneScanWindowMoved(before, jitter));
        assertTrue(CloneLogic.cloneScanWindowMoved(before, shifted));
        assertTrue(CloneLogic.cloneScanWindowMoved(
                before, nextWindow));
        assertFalse(CloneLogic.cloneScanWindowMoved("", jitter));
        assertFalse(CloneLogic.cloneScanWindowMoved(before, ""));
        // Jitter di tengah tidak mengkreditkan no-new/bawah;
        // hanya gerak nyata atau tepi semantik exact yang bisa.
        assertFalse(CloneLogic.cloneScanNoNewCredited(
                false, true, 900L,
                CloneLogic.cloneScanWindowMoved(before, jitter),
                false, false));
        assertFalse(CloneLogic.cloneScanNoNewCredited(
                false, true, 900L, false, true, false));

        // Semantik no-candidate di tengah: union 1-18, baseline
        // 1-22 belum terkumpul. Metode gesture habis tetapi
        // semantik tidak dimask, jadi belum exhausted/bawah/atas.
        TreeSet<Integer> journey = upToExcept(18);
        boolean knownMore = !journey.containsAll(upToExcept(22));
        int gestureMask = exhausted
                & ~CloneLogic.SCAN_METHOD_SEMANTIC;
        gestureMask = CloneLogic.cloneScanSemanticNoMoveMask(
                gestureMask,
                CloneLogic.SEMANTIC_NO_EXACT_CANDIDATE);
        assertFalse(CloneLogic.cloneScanMethodsExhausted(
                gestureMask));
        assertTrue(knownMore);
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 0, false, false,
                CloneLogic.cloneScanMethodsExhausted(gestureMask)
                        && !knownMore));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                true, false, true, journey, true, false, false,
                false));

        // Bawah exact lengkap sesudah perjalanan kontinu:
        // baseline 1-22, union 1-23, exact sole addition, tanpa
        // 24/ekstra. Umum 40/64, susut manual, dan ekstra tetap
        // dinilai sama tanpa hardcode.
        TreeSet<Integer> complete = upToExcept(23);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, complete, true, false, false,
                false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, complete, 23));
        for (int count : new int[]{40, 64}) {
            assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                    true, true, true, upToExcept(count), true,
                    false, false, false));
        }
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, upToExcept(5), true, false,
                false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, upToExcept(24), 23));

        // Locate 39/40 memakai gerbang/primitif yang sama:
        // jitter tengah tidak menjadi bawah, target diketahui
        // ada tidak dilewati, sel exact bawah boleh diketuk.
        TreeSet<Integer> snapshot = upToExcept(40);
        TreeSet<Integer> seenMid = upToExcept(32);
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                seenMid, snapshot, 40));
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 9, seenMid.size(), 0,
                true, true));
        assertFalse(CloneLogic.cloneScanWindowMoved(
                "29@207,30@207,39@1007,40@1007",
                "29@222,30@222,39@1022,40@1022"));
        for (int target : new int[]{39, 40}) {
            assertTrue(snapshot.contains(target));
            assertTrue(CloneLogic.exactCloneTapAcceptable(
                    520, 900, 660, 940, 500, 760, 680, 960,
                    590, 860, 720, 1280));
        }
    }

    @Test
    public void nearestSafePanelMovesMinimallyOnlyWhenCovering() {
        int[] same = CloneLogic.nearestSafePanelPosition(
                100, 100, 500, 500, 300, 100, 1080, 1920, 8);
        assertEquals(500, same[0]);
        assertEquals(500, same[1]);
        int[] moved = CloneLogic.nearestSafePanelPosition(
                550, 550, 500, 500, 300, 100, 1080, 1920, 8);
        // Geser minimum ke kanan target, bukan ke sudut jauh.
        assertEquals(559, moved[0]);
        assertEquals(500, moved[1]);
        int[] rect = CloneLogic.nearestSafePanelPosition(
                526, 300, 574, 1600, 500, 500, 300, 100, 1080, 1920, 8);
        assertTrue(rect[0] + 300 < 526 || rect[0] > 574);
    }

    @Test
    public void dialogClassifierRequiresCorrectPackageContext() {
        assertEquals(CloneLogic.DialogKind.CLONE_RATING,
                CloneLogic.classifyDialog(false, true, false, true,
                        false, false, false));
        assertEquals(CloneLogic.DialogKind.NONE,
                CloneLogic.classifyDialog(false, false, false, true,
                        false, false, false));
        assertEquals(CloneLogic.DialogKind.CLONE_NOTIFICATION,
                CloneLogic.classifyDialog(false, true, true, false,
                        false, false, false));
        assertEquals(CloneLogic.DialogKind.CLONE_POLICY_CANCEL,
                CloneLogic.classifyDialog(false, true, false, false,
                        false, true, true));
        assertEquals(CloneLogic.DialogKind.VMOS_POLICY,
                CloneLogic.classifyDialog(false, false, false, false,
                        true, true, true));
        assertEquals(CloneLogic.DialogKind.NONE,
                CloneLogic.classifyDialog(false, false, false, false,
                        false, true, true));
        assertEquals(CloneLogic.DialogKind.SYSTEM_NOTIFICATION,
                CloneLogic.classifyDialog(true, true, true, true,
                        true, true, true));
    }

    @Test
    public void wrongCloneTabIsExplicitPageNotUnknown() {
        assertEquals(CloneLogic.Page.CLONE_WRONG_TAB, CloneLogic.classifyPage(
                true, false, false, false, false, true,
                false, false, false, false, false, false));
        // Penanda eksplisit Pusat permainan menang atas header Clone
        // App/Alat yang masih terlihat di tab salah (runtime 2.0.3).
        assertEquals(CloneLogic.Page.CLONE_WRONG_TAB, CloneLogic.classifyPage(
                true, true, true, false, false, true,
                false, false, false, false, false, false));
        assertEquals(CloneLogic.Page.CLONE_MAIN, CloneLogic.classifyPage(
                true, true, true, false, false, false,
                false, false, false, false, false, false));
        assertEquals(CloneLogic.Page.PICK_APP, CloneLogic.classifyPage(
                true, false, false, true, false, true,
                false, false, false, false, false, false));
    }

    @Test
    public void addCloneCandidateRejectsBottomNavigation() {
        // Layar cloud 720x1280 density 2: FAB tambah di atas tab bawah.
        assertTrue(CloneLogic.addCloneCandidateScore(
                "Tambah clone", 592, 1010, 704, 1122, 720, 1280, 2f) >= 0);
        assertTrue(CloneLogic.addCloneCandidateScore(
                "", 600, 1020, 696, 1116, 720, 1280, 2f) >= 0);
        // Tab Temukan kanan-bawah: persegi dan terjauh, tetapi navigasi.
        assertEquals(-1, CloneLogic.addCloneCandidateScore(
                "Temukan", 600, 1170, 696, 1266, 720, 1280, 2f));
        assertEquals(-1, CloneLogic.addCloneCandidateScore(
                "", 600, 1170, 696, 1266, 720, 1280, 2f));
        assertEquals(-1, CloneLogic.addCloneCandidateScore(
                "Saya", 320, 1170, 416, 1266, 720, 1280, 2f));
        // Sel clone kiri/atas dan tombol lebar bukan FAB.
        assertEquals(-1, CloneLogic.addCloneCandidateScore(
                "", 40, 300, 152, 412, 720, 1280, 2f));
        assertEquals(-1, CloneLogic.addCloneCandidateScore(
                "", 420, 1010, 700, 1080, 720, 1280, 2f));
    }

    @Test
    public void exactAddClonePrefersProvenLowerFab() {
        int upper = CloneLogic.exactAddCloneScore("Tambah clone",
                548, 888, 660, 1000, 720, 1280, 2f);
        int lower = CloneLogic.exactAddCloneScore("Tambah clone",
                548, 1038, 660, 1150, 720, 1280, 2f);
        assertTrue(upper >= 0);
        assertTrue(lower > upper);
        // Ikon atas/search/banner/tab tidak lolos hanya karena label.
        assertEquals(-1, CloneLogic.exactAddCloneScore("Tambah clone",
                644, 48, 720, 144, 720, 1280, 2f));
        assertEquals(-1, CloneLogic.exactAddCloneScore("Tambah clone",
                116, 984, 528, 1048, 720, 1280, 2f));
        assertEquals(-1, CloneLogic.exactAddCloneScore("Tambah clone",
                548, 1170, 660, 1280, 720, 1280, 2f));
        assertEquals(-1, CloneLogic.exactAddCloneScore("",
                548, 1038, 660, 1150, 720, 1280, 2f));
    }

    @Test
    public void clickableAncestorMustRepresentOriginalNode() {
        // FAB bawah dengan ancestor kontainer selebar layar: pusat
        // ancestor jatuh di tab lain, wajib ditolak.
        assertFalse(CloneLogic.clickableAncestorAcceptable(
                548, 1038, 660, 1150, 0, 900, 720, 1280,
                720, 1280, 2f));
        assertFalse(CloneLogic.clickableAncestorAcceptable(
                548, 1038, 660, 1150, 0, 1038, 720, 1150,
                720, 1280, 2f));
        // Ancestor rapat di sekitar tombol/dialog diterima.
        assertTrue(CloneLogic.clickableAncestorAcceptable(
                548, 1038, 660, 1150, 540, 1030, 668, 1158,
                720, 1280, 2f));
        assertTrue(CloneLogic.clickableAncestorAcceptable(
                500, 700, 620, 760, 480, 680, 640, 780,
                720, 1280, 2f));
    }

    @Test
    public void pickAppBasicPairsOnlyWithSameRowPilih() {
        int basic = CloneLogic.pickAppBasicScore("VMOSCloud",
                264, 264, 471, 328, "PILIH", 586, 235, 690, 331,
                720, 1280);
        int cloneAppRow = CloneLogic.pickAppBasicScore("VMOSCloud",
                264, 264, 471, 328, "PILIH", 586, 611, 690, 707,
                720, 1280);
        assertTrue(basic >= 0);
        assertEquals(-1, cloneAppRow);
        assertEquals(-1, CloneLogic.pickAppBasicScore("Clone App",
                264, 640, 426, 704, "PILIH", 586, 611, 690, 707,
                720, 1280));
        assertEquals(-1, CloneLogic.pickAppBasicScore("VMOSCloud1",
                264, 264, 471, 328, "PILIH", 586, 235, 690, 331,
                720, 1280));
    }

    @Test
    public void pickAppEvidenceUsesPilihDescOnlyInCreationContext() {
        int score = CloneLogic.pickAppBasicScore("VMOSCloud",
                150, 224, 586, 342, "PILIH", 586, 235, 690, 331,
                720, 1280);
        assertTrue(score >= 0);
        assertTrue(CloneLogic.pickAppEvidence(false, score, true));
        // Check-only/Job 2: pasangan yang sama tidak menelan grid.
        assertFalse(CloneLogic.pickAppEvidence(false, score, false));
        assertTrue(CloneLogic.pickAppEvidence(true, -1, false));
        assertFalse(CloneLogic.pickAppEvidence(false, -1, true));
    }

    @Test
    public void renameEvidenceRequiresUbahNamaIkonAndControls() {
        assertTrue(CloneLogic.renameCloneEvidence(true, true, true, false));
        assertTrue(CloneLogic.renameCloneEvidence(true, true, false, false));
        assertTrue(CloneLogic.renameCloneEvidence(true, false, true, false));
        assertFalse(CloneLogic.renameCloneEvidence(true, false, false, true));
        assertFalse(CloneLogic.renameCloneEvidence(false, true, true, false));
        assertTrue(CloneLogic.renameCloneEvidence(false, true, true, true));
    }

    @Test
    public void renameEvidenceSurvivesKeyboardCoveringKlon() {
        // Pasangan Ikon/Ganti ikon hanya bukti Edit dalam konteks
        // pembuatan; alur awal tidak membuka keyboard untuk mencarinya.
        assertTrue(CloneLogic.renameCloneEvidence(
                false, false, false, true, true));
        assertTrue(CloneLogic.renameCloneEvidence(
                true, false, false, true, false));
        // Di luar konteks pembuatan pasangan ikon saja tidak cukup.
        assertFalse(CloneLogic.renameCloneEvidence(
                false, false, false, true, false));
        assertFalse(CloneLogic.renameCloneEvidence(
                false, false, false, false, true));
    }

    @Test
    public void confirmNeverHidesKeyboardOrEditsName() {
        // Keyboard tak terduga menutupi titik fallback: waiting aman,
        // bukan Back/edit. Tombol node yang terlihat tetap boleh diketuk.
        assertEquals(CloneLogic.CLONE_CONFIRM_KEYBOARD_BLOCKED,
                CloneLogic.cloneConfirmDecision(true, true, false, 1200,
                        true, 760, false, 720, 1280));
        assertEquals(CloneLogic.CLONE_CONFIRM_TAP_BUTTON,
                CloneLogic.cloneConfirmDecision(true, true, true, 1200,
                        true, 760, false, 720, 1280));
        assertEquals(CloneLogic.CLONE_CONFIRM_TAP_BUTTON,
                CloneLogic.cloneConfirmDecision(true, true, true, 600,
                        true, 760, false, 720, 1280));
        // Nama bukan bawaan tidak pernah mengetuk Klon.
        assertEquals(CloneLogic.CLONE_CONFIRM_WAIT,
                CloneLogic.cloneConfirmDecision(false, true, true, 1200,
                        false, Integer.MAX_VALUE, false, 720, 1280));
    }

    @Test
    public void confirmFallbackOnlyAfterDefaultNameAndKeyboardDown() {
        assertEquals(360, CloneLogic.cloneConfirmFallbackX(720));
        assertEquals(1200, CloneLogic.cloneConfirmFallbackY(1280));
        assertEquals(CloneLogic.CLONE_CONFIRM_TAP_FALLBACK,
                CloneLogic.cloneConfirmDecision(true, true, false, 1200,
                        false, Integer.MAX_VALUE, false, 720, 1280));
        assertFalse(CloneLogic.cloneConfirmFallbackAllowed(
                true, true, true, 760, false, 720, 1280));
        assertFalse(CloneLogic.cloneConfirmFallbackAllowed(
                false, true, false, Integer.MAX_VALUE, false, 720, 1280));
        assertFalse(CloneLogic.cloneConfirmFallbackAllowed(
                true, false, false, Integer.MAX_VALUE, false, 720, 1280));
        assertFalse(CloneLogic.cloneConfirmFallbackAllowed(
                true, true, false, Integer.MAX_VALUE, true, 720, 1280));
        assertFalse(CloneLogic.cloneConfirmFallbackAllowed(
                true, true, false, Integer.MAX_VALUE, false, 1280, 720));
    }

    @Test
    public void cloneNameMustStayDefaultBeforeKlonOnce() {
        // Persis Tsuma awal: VMOSCloud apa adanya, Clone App memberi
        // nomor. Nama target yang tertulis adalah tak terduga.
        assertTrue(CloneLogic.cloneDefaultNameVerified("VMOSCloud"));
        assertFalse(CloneLogic.cloneDefaultNameVerified(" VMOSCloud "));
        assertFalse(CloneLogic.cloneDefaultNameVerified("VMOSCloud3"));
        assertFalse(CloneLogic.cloneDefaultNameVerified("VMOSCloud03"));
        assertFalse(CloneLogic.cloneDefaultNameVerified(""));
        assertTrue(CloneLogic.cloneConfirmAllowed("VMOSCloud", 3, false));
        assertFalse(CloneLogic.cloneConfirmAllowed("VMOSCloud", 3, true));
        assertFalse(CloneLogic.cloneConfirmAllowed("VMOSCloud3", 3, false));
        assertFalse(CloneLogic.cloneConfirmAllowed("VMOSCloud", 0, false));
    }

    @Test
    public void verifyAfterKlonRequiresExactlyOneExpectedAddition() {
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(set(1, 2), true,
                        set(1, 2, 3), 3));
        assertEquals(CloneLogic.CLONE_VERIFY_NONE_YET,
                CloneLogic.cloneVerifyDecision(set(1, 2), true,
                        set(1, 2), 3));
        // Nomor berbeda, ekstra di atas target, dan celah yang ikut
        // terisi adalah mismatch; baseline hilang adalah bukti belum
        // lengkap. Keduanya jangan lanjut/membuat ulang.
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(set(1, 2), true,
                        set(1, 2, 4), 3));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(set(1, 2), true,
                        set(1, 2, 3, 4), 3));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(set(1, 3), true,
                        set(1, 2, 3, 4), 4));
        assertEquals(CloneLogic.CLONE_VERIFY_INCOMPLETE,
                CloneLogic.cloneVerifyDecision(set(1, 2), true,
                        set(1, 3), 3));
        // Baseline kosong yang sah berbeda dari baseline tak diketahui.
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(set(), true, set(1), 1));
        assertEquals(CloneLogic.CLONE_VERIFY_INCOMPLETE,
                CloneLogic.cloneVerifyDecision(set(), false,
                        set(1, 2, 3), 3));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(set(), false,
                        set(1, 2, 3, 4), 3));
    }


    @Test
    public void cloudJob2DraftFifteenSixteenApplyAndStartLock() {
        // Bukti cloud 2.0.30: draft 15–16, target lama 1–5, email
        // lama 1/2. Draft berbeda harus mengunci Mulai sampai apply.
        assertTrue(CloneLogic.job2DraftMismatch(15, 16, 1, 5));
        assertFalse(CloneLogic.job2DraftMismatch(15, 16, 15, 16));
        // Apply hanya menyimpan target lokal: gerbang kedaluwarsa atau
        // mesin jalan tidak boleh menggagalkan tap sah; Mulai tetap
        // dikunci terpisah oleh gerbang/mesin/draft mismatch.
        assertTrue(CloneLogic.job2RangeApplyAllowed(15, 16));
        assertFalse(CloneLogic.job2RangeApplyAllowed(16, 15));
        assertFalse(CloneLogic.job2RangeApplyAllowed(0, 1));
        assertTrue(CloneLogic.job2RangeApplyLog(true, 15, 16, 15, 16,
                false, false, "sentuh").contains("apply=diterima"));
        assertTrue(CloneLogic.job2RangeApplyLog(false, 16, 15, 1, 5,
                true, false, "klik/aksesibilitas")
                .contains("apply=ditolak"));
        // Fallback Activity hanya untuk DOWN+UP di dalam tombol yang
        // belum ditangani klik normal pada DOWN yang sama.
        assertTrue(CloneLogic.job2ApplyFallbackClick(true, true, false));
        assertFalse(CloneLogic.job2ApplyFallbackClick(true, true, true));
        assertFalse(CloneLogic.job2ApplyFallbackClick(true, false, false));
        assertFalse(CloneLogic.job2ApplyFallbackClick(false, true, false));
        assertEquals(1330000, CloneLogic.job2ApplyRangeViewId());
        assertTrue(CloneLogic.job2ApplyRangeViewId()
                != CloneLogic.emailFieldViewId(15));
        assertTrue(CloneLogic.job2ApplyRangeViewId()
                != CloneLogic.emailFieldViewId(16));
    }

    @Test
    public void cloudPartialScanSequenceNeverAllowsRecreateOrAdvance() {
        TreeSet<Integer> baseline = upToExcept(14);
        TreeSet<Integer> threeToSixteen = upToExcept(16, 1, 2);
        TreeSet<Integer> oneToFourteen = upToExcept(14);
        TreeSet<Integer> threeToSeventeen = upToExcept(17, 1, 2);

        // 3–16 membuktikan tambahan target+ekstra walau 1–2 terlewat.
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, threeToSixteen, 15));
        // 1–14 sesudah Klon dapat menyembunyikan 15 di bawah lipatan;
        // hasil ini tidak boleh membuka Buat ulang.
        assertEquals(CloneLogic.CLONE_VERIFY_NONE_YET,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, oneToFourteen, 15));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                false, true, baseline, oneToFourteen, 15));
        assertFalse(CloneLogic.cloneCreationAllowedAfterScan(
                false, CloneLogic.CLONE_INTENT_CONFIRM_SENT, true,
                true, baseline, oneToFourteen, 15));
        // 3–17 adalah target+ekstra: jangan maju ke 16/17, jangan buat lagi.
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, threeToSeventeen, 15));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, true, baseline, threeToSeventeen, 15));
        assertFalse(CloneLogic.cloneCreationAllowedAfterScan(
                true, CloneLogic.CLONE_INTENT_CONFIRM_SENT, true,
                true, baseline, threeToSeventeen, 15));

        // Satu-satunya Buat ulang sah: scan lengkap persis baseline.
        assertTrue(CloneLogic.cloneRecreateAllowed(
                true, true, baseline, oneToFourteen, 15));
        assertTrue(CloneLogic.cloneCreationAllowedAfterScan(
                true, CloneLogic.CLONE_INTENT_CONFIRM_SENT, true,
                true, baseline, oneToFourteen, 15));
        // Tanpa permintaan eksplisit atau baseline tak diketahui tetap tidak.
        assertFalse(CloneLogic.cloneCreationAllowedAfterScan(
                true, CloneLogic.CLONE_INTENT_CONFIRM_SENT, false,
                true, baseline, oneToFourteen, 15));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, false, baseline, oneToFourteen, 15));
        // Target sudah ada secara exact juga bukan alasan membuat ulang.
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, true, baseline, upToExcept(15), 15));
    }

    @Test
    public void klonButtonAtCloudBoundsAccepted() {
        assertTrue(CloneLogic.cloneConfirmButtonAcceptable(
                "Klon", 30, 1150, 690, 1250, 720, 1280, 2f));
        assertFalse(CloneLogic.cloneConfirmButtonAcceptable(
                "Clone", 548, 1170, 660, 1280, 720, 1280, 2f));
        assertFalse(CloneLogic.cloneConfirmButtonAcceptable(
                "Klon", 30, 500, 690, 600, 720, 1280, 2f));
        assertFalse(CloneLogic.cloneConfirmButtonAcceptable(
                "Batal", 30, 1150, 690, 1250, 720, 1280, 2f));
        // Layout resize di atas keyboard hanya sah dalam bukti Edit.
        assertTrue(CloneLogic.cloneConfirmButtonAcceptableInEdit(
                "Klon", 30, 560, 690, 640, 720, 1280, 2f));
        assertFalse(CloneLogic.cloneConfirmButtonAcceptableInEdit(
                "Clone", 548, 560, 660, 640, 720, 1280, 2f));
    }

    @Test
    public void job1RecoveryContinuesFromCurrentAdvancedPage() {
        assertEquals(CloneLogic.JOB1_RECOVERY_RENAME,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.RENAME_CLONE, 3,
                        CloneLogic.CLONE_INTENT_TARGET, false));
        assertEquals(CloneLogic.JOB1_RECOVERY_RENAME,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.RENAME_CLONE, 3,
                        CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, false));
        assertEquals(CloneLogic.JOB1_RECOVERY_CHOOSE,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.PICK_APP, 3,
                        CloneLogic.CLONE_INTENT_TARGET, false));
        assertEquals(CloneLogic.JOB1_RECOVERY_SCAN,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.CLONE_MAIN, 3,
                        CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, false));
        assertEquals(CloneLogic.JOB1_RECOVERY_SCAN,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.UNKNOWN, 3,
                        CloneLogic.CLONE_INTENT_TARGET, false));
        assertEquals(CloneLogic.JOB1_RECOVERY_VERIFY,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.RENAME_CLONE, 3,
                        CloneLogic.CLONE_INTENT_CONFIRM_SENT, false));
        assertEquals(CloneLogic.JOB1_RECOVERY_SCAN,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.RENAME_CLONE, 3,
                        CloneLogic.CLONE_INTENT_TARGET, true));
        assertEquals(CloneLogic.JOB1_RECOVERY_SCAN,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.PICK_APP, 0,
                        CloneLogic.CLONE_INTENT_NONE, false));
    }

    @Test
    public void confirmRecoveryUsesPhaseWhenSnapshotUnknown() {
        // Jeda CONFIRM + snapshot unknown (Tsuma di depan):
        // lanjut Edit, bukan pindai/FAB/waiting Pilih APP yang salah.
        assertEquals(CloneLogic.JOB1_RECOVERY_RENAME,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.UNKNOWN, 3,
                        CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, false,
                        CloneLogic.JOB1_STAGE_RENAME_CONFIRM));
        assertEquals(CloneLogic.JOB1_RECOVERY_CHOOSE,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.UNKNOWN, 3,
                        CloneLogic.CLONE_INTENT_TARGET, false,
                        CloneLogic.JOB1_STAGE_ADD_CHOOSE));
        // Halaman nyata tetap menang atas tahap terakhir.
        assertEquals(CloneLogic.JOB1_RECOVERY_SCAN,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.CLONE_MAIN, 3,
                        CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, false,
                        CloneLogic.JOB1_STAGE_RENAME_CONFIRM));
        assertEquals(CloneLogic.JOB1_RECOVERY_CHOOSE,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.PICK_APP, 3,
                        CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, false,
                        CloneLogic.JOB1_STAGE_RENAME_CONFIRM));
        assertEquals(CloneLogic.JOB1_RECOVERY_RENAME,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.RENAME_CLONE, 3,
                        CloneLogic.CLONE_INTENT_TARGET, false,
                        CloneLogic.JOB1_STAGE_ADD_CHOOSE));
        // Klon terkirim tetap hanya verifikasi.
        assertEquals(CloneLogic.JOB1_RECOVERY_VERIFY,
                CloneLogic.job1RecoveryDecision(
                        CloneLogic.Page.UNKNOWN, 3,
                        CloneLogic.CLONE_INTENT_CONFIRM_SENT, false,
                        CloneLogic.JOB1_STAGE_RENAME_CONFIRM));
    }

    @Test
    public void restoreAfterProcessDeathAsksUser() {
        assertEquals(CloneLogic.RESTORE_ASK_USER,
                CloneLogic.restoreDecision(true, false, false, false, 1000));
        assertEquals(CloneLogic.RESTORE_ASK_USER,
                CloneLogic.restoreDecision(true, false, true, true, 1000));
        assertEquals(CloneLogic.RESTORE_HOLD,
                CloneLogic.restoreDecision(true, true, false, false, 1000));
        assertEquals(CloneLogic.RESTORE_HOLD,
                CloneLogic.restoreDecision(false, false, true, false, 1000));
        assertEquals(CloneLogic.RESTORE_RUN,
                CloneLogic.restoreDecision(false, false, true, true, 1000));
        assertEquals(CloneLogic.RESTORE_ASK_USER,
                CloneLogic.restoreDecision(false, false, true, true,
                        16L * 60L * 1000L));
    }

    @Test
    public void contextualWrongTabNeedsGraceAndNoStrongGrid() {
        assertFalse(CloneLogic.wrongCloneTabDecision(
                true, false, false, false, false, true, false));
        assertTrue(CloneLogic.wrongCloneTabDecision(
                true, false, false, false, false, true, true));
        assertFalse(CloneLogic.wrongCloneTabDecision(
                true, false, false, true, true, true, true));
        assertFalse(CloneLogic.wrongCloneTabDecision(
                true, true, false, false, true, true, true));
        assertFalse(CloneLogic.wrongCloneTabDecision(
                false, false, false, false, true, true, true));
    }

    @Test
    public void scrolledGridWithManyClonesIsNotWrongTab() {
        // Grid terbuka tergulir: basic/judul/search di luar layar,
        // tetapi nomor exact berbeda + FAB Tambah clone terlihat.
        assertTrue(CloneLogic.cloneGridEvidence(
                false, 4, true, false, true, false, false, false));
        assertEquals(CloneLogic.Page.CLONE_MAIN,
                CloneLogic.classifyPage(true, false, false, false, false,
                        true, true, false, false, false, false, false,
                        false));
        // FAB sesaat tersembunyi: tiga nomor + tab Clone bawah cukup
        // untuk pindai, bukan untuk langsung membuat clone.
        assertTrue(CloneLogic.cloneGridEvidence(
                false, 3, false, false, true, false, false, false));
        // Satu nomor tanpa konteks lain belum cukup; Pilih APP/daftar
        // aplikasi tidak boleh menjadi grid hanya karena satu label.
        assertFalse(CloneLogic.cloneGridEvidence(
                false, 1, true, false, false, false, false, false));
        // Daftar clone di tab Saya/Temukan atau Pusat permainan tetap
        // tab salah walau nomor dan FAB-like evidence terlihat.
        assertFalse(CloneLogic.cloneGridEvidence(
                false, 4, true, false, true, false, true, false));
        assertFalse(CloneLogic.cloneGridEvidence(
                false, 4, true, false, true, false, false, true));
        // Bukti lama basic+FAB+search tetap grid.
        assertTrue(CloneLogic.cloneGridEvidence(
                true, 0, true, true, false, false, false, false));
    }

    @Test
    public void cloneDerivativePagesAreExplicitWrongPage() {
        // Cloud 2.0.39: Tema saya + Default/Warna tanpa tab bawah.
        assertTrue(CloneLogic.cloneWrongPageEvidence(
                true, true, false, false, false, false));
        assertFalse(CloneLogic.cloneWrongPageEvidence(
                false, true, false, false, false, false));
        assertTrue(CloneLogic.cloneWrongPageEvidence(
                false, false, true, true, false, false));
        assertTrue(CloneLogic.cloneWrongPageEvidence(
                false, false, false, false, true, false));
        assertTrue(CloneLogic.cloneWrongPageEvidence(
                false, false, false, false, false, true));
        assertFalse(CloneLogic.cloneWrongPageEvidence(
                false, false, false, false, false, false));
        assertFalse(CloneLogic.ownAppHoldExpired(1000L, 30999L));
        assertTrue(CloneLogic.ownAppHoldExpired(1000L, 31000L));
    }

    @Test
    public void wrongTabRecoveryDoesNotRepeatSameBackAfterWaiting() {
        int mask = 0;
        int method = CloneLogic.nextWrongTabRecovery(mask, false, true);
        assertEquals(CloneLogic.WRONG_TAB_BACK, method);
        mask |= method;
        method = CloneLogic.nextWrongTabRecovery(mask, false, true);
        assertEquals(CloneLogic.WRONG_TAB_CLONE_SEGMENT, method);
        mask |= method;
        method = CloneLogic.nextWrongTabRecovery(mask, false, true);
        assertEquals(CloneLogic.WRONG_TAB_RELAUNCH, method);
        mask |= method;
        // Waiting choice mereset budget, bukan mask: siklus berikut
        // mulai dari segmen tab, bukan Back yang sama.
        assertEquals(CloneLogic.WRONG_TAB_CLONE_SEGMENT,
                CloneLogic.nextWrongTabRecovery(mask, false, true));
        // Node tab Clone yang terekspos dipakai sebelum segmen relatif.
        assertEquals(CloneLogic.WRONG_TAB_CLONE_NODE,
                CloneLogic.nextWrongTabRecovery(
                        CloneLogic.WRONG_TAB_BACK, true, true));
        // UNKNOWN kontekstual tanpa bukti tab eksplisit tidak boleh
        // mengetuk segmen navigasi bawah.
        assertEquals(CloneLogic.WRONG_TAB_RELAUNCH,
                CloneLogic.nextWrongTabRecovery(
                        CloneLogic.WRONG_TAB_BACK, false, false));
    }

    @Test
    public void identicalLogLinesAreRateLimited() {
        assertTrue(CloneLogic.shouldAppendLog(null, 0, "x", 1000));
        assertFalse(CloneLogic.shouldAppendLog("x", 1000, "x", 5000));
        assertTrue(CloneLogic.shouldAppendLog("x", 1000, "x", 11000));
        assertTrue(CloneLogic.shouldAppendLog("x", 1000, "y", 5000));
    }

    @Test
    public void layoutHelpersKeepControlsAboveTabs() {
        assertTrue(CloneLogic.welcomeFooterBottomPaddingDp(0) >= 36);
        assertEquals(60, CloneLogic.welcomeFooterBottomPaddingDp(24));
        assertTrue(CloneLogic.shouldScrollJob2PickOnEnter(1, false));
        assertTrue(CloneLogic.shouldScrollJob2PickOnEnter(2, false));
        assertFalse(CloneLogic.shouldScrollJob2PickOnEnter(0, false));
        assertFalse(CloneLogic.shouldScrollJob2PickOnEnter(2, true));
    }

    @Test
    public void connectionLogDedupesSameStateAndShortFlaps() {
        long t = 100000L;
        // Keadaan sama = rebind semu, tidak dicatat.
        assertEquals(CloneLogic.CONNECTION_LOG_SILENT,
                CloneLogic.connectionLogDecision(1, t, 0, true, false, t + 1000));
        assertEquals(CloneLogic.CONNECTION_LOG_SILENT,
                CloneLogic.connectionLogDecision(0, t, 0, false, false, t + 1000));
        // Pasangan singkat di luar pekerjaan diringkas.
        assertEquals(CloneLogic.CONNECTION_LOG_SILENT,
                CloneLogic.connectionLogDecision(1, t, 0, false, false, t + 3000));
        assertEquals(CloneLogic.CONNECTION_LOG_SILENT,
                CloneLogic.connectionLogDecision(0, t + 3000, 1, true, false, t + 5000));
        // Putus di tengah pekerjaan selalu fakta yang dicatat.
        assertEquals(CloneLogic.CONNECTION_LOG_WRITE,
                CloneLogic.connectionLogDecision(1, t, 0, false, true, t + 3000));
        // Transisi stabil sesudah jeda panjang dicatat + ringkasan.
        assertEquals(CloneLogic.CONNECTION_LOG_WRITE_SUMMARY,
                CloneLogic.connectionLogDecision(0, t, 3, true, false, t + 60000));
        // Sambungan pertama proses bukan berita; putus pertama dicatat.
        assertEquals(CloneLogic.CONNECTION_LOG_SILENT,
                CloneLogic.connectionLogDecision(-1, 0, 0, true, false, t));
        assertEquals(CloneLogic.CONNECTION_LOG_WRITE,
                CloneLogic.connectionLogDecision(-1, 0, 0, false, false, t));
    }

    @Test
    public void connectionLogIsRateLimitedButTransitionsRemain() {
        assertTrue(CloneLogic.shouldLogConnection(0, 0, 1000));
        assertTrue(CloneLogic.shouldLogConnection(1000, 1, 2000));
        assertFalse(CloneLogic.shouldLogConnection(1000, 2, 2000));
        assertTrue(CloneLogic.shouldLogConnection(1000, 99, 61000));
    }

    @Test
    public void sudahSesuaiOpensManualChoicesWithoutInventingAll() {
        assertEquals(Arrays.asList(2), CloneLogic.selectJob2Numbers(
                2, 0, set(), 2, 1, 3, set()));
        assertEquals(Arrays.asList(1, 2, 3), CloneLogic.selectJob2Numbers(
                2, 1, set(), 1, 1, 3, set()));
        assertEquals(Arrays.asList(2, 5), CloneLogic.selectJob2Numbers(
                2, 2, set(), 1, 1, 3, set(2, 5, 99)));
        assertTrue(CloneLogic.selectJob2Numbers(
                2, 3, set(), 1, 1, 3, set()).isEmpty());
        assertTrue(CloneLogic.selectJob2Numbers(
                0, 0, set(1, 2), 2, 1, 2, set()).isEmpty());
        assertEquals(Arrays.asList(2), CloneLogic.selectJob2Numbers(
                1, 1, set(2), 1, 1, 3, set()));
    }

    @Test
    public void partialEvidenceUnionNeverDeletesRecordedNumbers() {
        // Inventory tidak dipangkas AUTO_MAX (audit 2.0.78): nomor
        // di atas batas produk 40 tetap terbaca/tercatat.
        assertEquals(set(1, 2, 5, 99),
                CloneLogic.unionObserved(set(1, 2), set(2, 5, 99)));
        assertEquals(set(1, 2),
                CloneLogic.unionObserved(set(1, 2), set()));
    }

    @Test
    public void pauseResumeStopMatrixIsExplicit() {
        assertEquals(CloneLogic.CONTROL_PAUSE, CloneLogic.controlDecision(
                true, false, false, CloneLogic.CONTROL_PAUSE));
        assertEquals(CloneLogic.CONTROL_NONE, CloneLogic.controlDecision(
                true, true, false, CloneLogic.CONTROL_PAUSE));
        assertEquals(CloneLogic.CONTROL_RESUME, CloneLogic.controlDecision(
                true, true, false, CloneLogic.CONTROL_RESUME));
        assertEquals(CloneLogic.CONTROL_RESUME, CloneLogic.controlDecision(
                true, true, true, CloneLogic.CONTROL_RESUME));
        assertEquals(CloneLogic.CONTROL_NONE, CloneLogic.controlDecision(
                true, false, true, CloneLogic.CONTROL_RESUME));
        assertEquals(CloneLogic.CONTROL_STOP, CloneLogic.controlDecision(
                true, true, false, CloneLogic.CONTROL_STOP));
        assertEquals(CloneLogic.CONTROL_STOP, CloneLogic.controlDecision(
                true, true, true, CloneLogic.CONTROL_STOP));
        assertEquals(CloneLogic.CONTROL_NONE, CloneLogic.controlDecision(
                false, true, false, CloneLogic.CONTROL_STOP));
    }

    @Test
    public void staleStopEpochCallbackCannotPressClone() {
        assertTrue(CloneLogic.cloneConfirmAllowedAtEpoch(
                "VMOSCloud", 11, false, 7, 7, true, false, false));
        assertFalse(CloneLogic.cloneConfirmAllowedAtEpoch(
                "VMOSCloud", 11, false, 7, 8, true, false, false));
        assertFalse(CloneLogic.cloneConfirmAllowedAtEpoch(
                "VMOSCloud", 11, false, 7, 7, true, true, false));
        assertFalse(CloneLogic.cloneConfirmAllowedAtEpoch(
                "VMOSCloud", 11, false, 7, 7, false, false, false));
        assertTrue(CloneLogic.stoppedCloneMessage(
                CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, 11, false)
                .contains("Dihentikan sebelum Klon"));
        assertTrue(CloneLogic.stoppedCloneMessage(
                CloneLogic.CLONE_INTENT_CONFIRM_SENT, 11, false)
                .contains("sesudah Klon terkirim"));
    }

    @Test
    public void restoreStoppedStateNeverRuns() {
        // Engine tidak aktif tidak direstore; keputusan restore untuk
        // waiting/Pause user selalu hold, bukan run diam-diam.
        assertEquals(CloneLogic.RESTORE_HOLD, CloneLogic.restoreDecision(
                true, false, true, false, 0));
        assertEquals(CloneLogic.RESTORE_HOLD, CloneLogic.restoreDecision(
                false, true, true, false, 0));
        assertEquals(CloneLogic.RESTORE_ASK_USER, CloneLogic.restoreDecision(
                true, false, false, false, 0));
    }

    @Test
    public void slowCreationBoundariesGivePauseWindowButCheckOnlyDoesNot() {
        // Cloud 2.0.10: 3/4 detik belum cukup bagi manusia menemukan Pause.
        assertEquals(5000L, CloneLogic.creationBoundaryDelayMs(2, false, 1));
        assertEquals(5000L, CloneLogic.creationBoundaryDelayMs(2, false, 2));
        assertEquals(5000L, CloneLogic.creationBoundaryDelayMs(2, false, 3));
        assertEquals(6000L, CloneLogic.creationBoundaryDelayMs(2, false, 4));
        assertEquals(5000L, CloneLogic.creationStartHoldMs(2, false));
        assertEquals(1500L, CloneLogic.creationStartHoldMs(1, false));
        assertEquals(0L, CloneLogic.creationStartHoldMs(0, false));
        assertEquals(0L, CloneLogic.creationStartHoldMs(2, true));
        assertEquals(0L, CloneLogic.creationBoundaryDelayMs(2, true, 4));
        assertEquals(0L, CloneLogic.creationBoundaryDelayMs(0, false, 4));
        assertTrue(CloneLogic.creationBoundaryDelayMs(1, false, 4) > 0);
    }

    @Test
    public void activeJob1ControlBarShowsOutsideOwnAppEvenIfPanelHidden() {
        // Pause/Berhenti langsung terlihat, tanpa mengetuk bola dulu.
        assertTrue(CloneLogic.activeControlBarVisible(
                false, false, true, true, true, 1, false));
        assertTrue(CloneLogic.activeControlBarVisible(
                false, true, true, true, true, 1, false));
        // Di Tsuma sendiri footer MainActivity yang memegang kendali.
        assertFalse(CloneLogic.activeControlBarVisible(
                true, true, false, true, true, 1, false));
        // Bukti cloud 2.0.31: tombol Pakai rentang y384–445 tertutup
        // bar jangkar y360–484 bila event a11y aplikasi lain terlambat
        // membalik foreground. MainActivity resumed harus menang.
        assertTrue(CloneLogic
                .ownAppForegroundAfterAccessibilityEvent(true));
        assertFalse(CloneLogic.activeControlBarVisible(
                CloneLogic.ownAppForegroundAfterAccessibilityEvent(true),
                true, false, true, false, 0, true));
        assertFalse(CloneLogic
                .ownAppForegroundAfterAccessibilityEvent(false));
        // Pelajaran rujukan: event bukan penggerak workflow. Package
        // eksternal sama berulang tidak merekonstruksi panel; transisi
        // package dan keluar dari Tsuma sendiri tetap diproses.
        assertFalse(CloneLogic
                .accessibilityWindowEventNeedsPanelReconcile(
                        "com.pengyou.cloneapp", "com.pengyou.cloneapp",
                        false));
        assertTrue(CloneLogic
                .accessibilityWindowEventNeedsPanelReconcile(
                        "com.pengyou.cloneapp",
                        "com.geniuscloud.overseasplatform", false));
        assertTrue(CloneLogic
                .accessibilityWindowEventNeedsPanelReconcile(
                        "com.pengyou.cloneapp", "com.pengyou.cloneapp",
                        true));
        assertTrue(CloneLogic
                .accessibilityWindowEventNeedsPanelReconcile(
                        "", "com.pengyou.cloneapp", false));
        assertFalse(CloneLogic
                .accessibilityWindowEventNeedsPanelReconcile(
                        "com.pengyou.cloneapp", "", false));
        // Tanpa izin overlay bar tidak bisa dipasang.
        assertFalse(CloneLogic.activeControlBarVisible(
                false, true, false, false, true, 1, false));
        // Mesin mati + panel disembunyikan tetap sembunyi.
        assertFalse(CloneLogic.activeControlBarVisible(
                false, true, true, true, false, 0, false));
        // Keputusan menunggu/selesai tetap boleh tampil seperti sebelumnya.
        assertTrue(CloneLogic.activeControlBarVisible(
                false, true, true, true, false, 0, true));
        // Cloud 2.0.39: Pekerjaan 2 dan konfirmasi Berhenti juga wajib
        // terlihat walau panel biasa disembunyikan/tidak diminta.
        assertTrue(CloneLogic.activeControlBarVisible(
                false, false, true, true, true, 2, false));
        assertTrue(CloneLogic.activeControlBarVisible(
                false, false, true, true, false, 0, true));
    }

    @Test
    public void resumeRearmsHoldBeforeKlonAtEverySpeed() {
        // Cloud 2.0.9: sesudah Lanjut, Klon terkirim sebelum Pause kedua.
        assertEquals(4000L, CloneLogic.resumeBeforeKlonHoldMs(
                2, false, CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED));
        assertEquals(2000L, CloneLogic.resumeBeforeKlonHoldMs(
                1, false, CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED));
        assertEquals(1200L, CloneLogic.resumeBeforeKlonHoldMs(
                0, false, CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED));
        assertTrue(CloneLogic.resumeGraceMs(
                0, false, CloneLogic.CLONE_INTENT_TARGET) >= 800L);
        assertTrue(CloneLogic.resumeGraceMs(
                2, false, CloneLogic.CLONE_INTENT_TARGET) >= 1500L);
        // Check-only tidak diperlambat; Klon terkirim tidak ditahan ulang.
        assertEquals(0L, CloneLogic.resumeBeforeKlonHoldMs(
                2, true, CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED));
        assertEquals(0L, CloneLogic.resumeBeforeKlonHoldMs(
                2, false, CloneLogic.CLONE_INTENT_CONFIRM_SENT));
        assertEquals(0L, CloneLogic.resumeGraceMs(
                2, false, CloneLogic.CLONE_INTENT_CONFIRM_SENT));
    }

    @Test
    public void sakuraFrameRhythmIsV1FiftyMsWithClampedDt() {
        assertTrue(CloneLogic.sakuraFrameDue(0L, 1000L));
        assertFalse(CloneLogic.sakuraFrameDue(1000L, 1047L));
        assertTrue(CloneLogic.sakuraFrameDue(1000L, 1048L));
        assertTrue(CloneLogic.sakuraFrameDue(1000L, 1050L));
        assertEquals(0f, CloneLogic.sakuraDtSeconds(1000L, 1000L), 0.0001f);
        assertEquals(0.05f, CloneLogic.sakuraDtSeconds(1000L, 1050L), 0.0001f);
        // Jeda panjang (scroll/detach) tidak membuat kelopak melompat.
        assertEquals(0.08f, CloneLogic.sakuraDtSeconds(1000L, 5000L), 0.0001f);
        assertEquals(0f, CloneLogic.sakuraDtSeconds(5000L, 1000L), 0.0001f);
    }

    @Test
    public void job2GateAndDraftAndLoginBindingAreExact() {
        assertTrue(CloneLogic.job2GateStillValid(2, 5, 5, false));
        assertFalse(CloneLogic.job2GateStillValid(2, 5, 6, false));
        assertFalse(CloneLogic.job2GateStillValid(1, 5, 5, true));
        assertEquals(10, CloneLogic.normalizeDraftRange(10, 5, true)[0]);
        assertEquals(10, CloneLogic.normalizeDraftRange(10, 5, true)[1]);
        assertEquals(5, CloneLogic.normalizeDraftRange(10, 5, false)[0]);
        assertEquals(5, CloneLogic.normalizeDraftRange(10, 5, false)[1]);
        assertFalse(CloneLogic.loginPackageAdoptable(
                "com.clone.old", "", false, "id.tsuma.assistant2",
                "com.cloneapp.cloneapp.dualspace"));
        assertTrue(CloneLogic.loginPackageAdoptable(
                "com.clone.old", "", true, "id.tsuma.assistant2",
                "com.cloneapp.cloneapp.dualspace"));
        assertFalse(CloneLogic.loginPackageAdoptable(
                "com.clone.other", "com.clone.old", true,
                "id.tsuma.assistant2", "com.cloneapp.cloneapp.dualspace"));
    }

    @Test
    public void stopIsNeverDebouncedByPauseOrResume() {
        assertTrue(CloneLogic.controlDebounceAccept(1000L,
                CloneLogic.CONTROL_PAUSE, 12L,
                CloneLogic.CONTROL_STOP, 12L, 1100L));
        assertTrue(CloneLogic.controlDebounceAccept(1000L,
                CloneLogic.CONTROL_RESUME, 12L,
                CloneLogic.CONTROL_STOP, 12L, 1100L));
        assertFalse(CloneLogic.controlDebounceAccept(1000L,
                CloneLogic.CONTROL_PAUSE, 12L,
                CloneLogic.CONTROL_RESUME, 12L, 1100L));
        assertFalse(CloneLogic.controlDebounceAccept(1000L,
                CloneLogic.CONTROL_RESUME, 12L,
                CloneLogic.CONTROL_PAUSE, 12L, 1100L));
        assertFalse(CloneLogic.controlDebounceAccept(1000L,
                CloneLogic.CONTROL_PAUSE, 12L,
                CloneLogic.CONTROL_PAUSE, 12L, 1100L));
        assertTrue(CloneLogic.controlDebounceAccept(1000L,
                CloneLogic.CONTROL_PAUSE, 12L,
                CloneLogic.CONTROL_RESUME, 12L, 1700L));
    }

    @Test
    public void staleCommandForOldJobCannotResumeOrStopNewJob() {
        assertEquals(CloneLogic.CONTROL_NONE,
                CloneLogic.controlDecisionForRun(true, true, false,
                        CloneLogic.CONTROL_RESUME, 11L, 12L, 11L));
        assertEquals(CloneLogic.CONTROL_NONE,
                CloneLogic.controlDecisionForRun(true, false, false,
                        CloneLogic.CONTROL_PAUSE, 11L, 12L, 11L));
        assertEquals(CloneLogic.CONTROL_NONE,
                CloneLogic.controlDecisionForRun(true, true, false,
                        CloneLogic.CONTROL_STOP, 11L, 12L, 11L));
        assertEquals(CloneLogic.CONTROL_STOP,
                CloneLogic.controlDecisionForRun(false, false, false,
                        CloneLogic.CONTROL_STOP, 11L, 11L, 11L));
        assertEquals(CloneLogic.CONTROL_RESUME,
                CloneLogic.controlDecisionForRun(true, true, false,
                        CloneLogic.CONTROL_RESUME, 12L, 12L, 11L));
        assertFalse(CloneLogic.waitingChoiceAllowedForRun(
                11L, 12L, 11L, true, true));
        assertTrue(CloneLogic.waitingChoiceAllowedForRun(
                12L, 12L, 11L, true, true));
    }

    @Test
    public void savedWaitingRebindOnlyForExplicitValidRun() {
        // Service idle sesudah update/toggle: waiting sah dipulihkan,
        // tetapi restore-nya sendiri tetap HOLD sampai pilihan user.
        assertEquals(CloneLogic.WAITING_REBIND_RESTORE,
                CloneLogic.savedWaitingRebindDecision(
                        13L, 13L, 12L, true, true, false, 0L, false));
        // Sudah terikat pada run/waiting yang sama: cukup jadwalkan loop.
        assertEquals(CloneLogic.WAITING_REBIND_ALREADY,
                CloneLogic.savedWaitingRebindDecision(
                        13L, 13L, 12L, true, true, true, 13L, true));
        // Divergen pada run yang sama dipulihkan dari Store.
        assertEquals(CloneLogic.WAITING_REBIND_RESTORE,
                CloneLogic.savedWaitingRebindDecision(
                        13L, 13L, 12L, true, true, true, 13L, false));
        // Tombstone, run basi, bukan waiting, dan run lain yang berjalan
        // tidak pernah dihidupkan/dibajak.
        assertEquals(CloneLogic.WAITING_REBIND_REJECT,
                CloneLogic.savedWaitingRebindDecision(
                        13L, 13L, 13L, true, true, false, 0L, false));
        assertEquals(CloneLogic.WAITING_REBIND_REJECT,
                CloneLogic.savedWaitingRebindDecision(
                        12L, 13L, 11L, true, true, false, 0L, false));
        assertEquals(CloneLogic.WAITING_REBIND_REJECT,
                CloneLogic.savedWaitingRebindDecision(
                        13L, 13L, 12L, true, false, false, 0L, false));
        assertEquals(CloneLogic.WAITING_REBIND_REJECT,
                CloneLogic.savedWaitingRebindDecision(
                        13L, 13L, 12L, true, true, true, 14L, true));
    }

    @Test
    public void savedWaitingAfterUpdateNeedsFreshRevisionThenStarts() {
        // Sesudah update/proses baru waiting tersimpan tetap HOLD:
        // restore tidak bertindak sebelum ketukan eksplisit.
        assertEquals(CloneLogic.RESTORE_HOLD,
                CloneLogic.restoreDecisionForRun(true, true, true,
                        false, 1000L, 13L, 12L));
        // Tombol render revisi lama (struktur lama tidak memuat
        // waitingAt) ditolak; token struktur revisi baru berbeda
        // sehingga panel/Main membangun tombol segar yang enabled.
        assertEquals(CloneLogic.WAITING_CHOICE_REJECT_STALE,
                CloneLogic.waitingChoiceDecision(13L, 13L, 12L,
                        true, true, 100L, 200L, true));
        assertFalse(CloneLogic.waitingStructureToken(
                13L, "verify-clone", 100L, "pesan sama").equals(
                CloneLogic.waitingStructureToken(
                        13L, "verify-clone", 200L, "pesan sama")));
        // Periksa ulang dari tombol segar pada run exact yang sama
        // diterima untuk bind + mulai tick, walau waiting+paused.
        assertEquals(CloneLogic.WAITING_CHOICE_ACCEPT_BIND_START,
                CloneLogic.waitingChoiceDecision(13L, 13L, 12L,
                        true, true, 200L, 200L, true));
        // Service belum terikat dan tombstone tidak pernah diterima;
        // Berhenti untuk run aktif tetap tersedia.
        assertEquals(CloneLogic.WAITING_CHOICE_REJECT_UNBOUND,
                CloneLogic.waitingChoiceDecision(13L, 13L, 12L,
                        true, true, 200L, 200L, false));
        assertEquals(CloneLogic.WAITING_CHOICE_REJECT_STALE,
                CloneLogic.waitingChoiceDecision(13L, 13L, 13L,
                        true, true, 200L, 200L, true));
        assertEquals(CloneLogic.CONTROL_STOP,
                CloneLogic.controlDecisionForRun(true, true, true,
                        CloneLogic.CONTROL_STOP, 13L, 13L, 12L));
    }

    @Test
    public void panelLogoToggleMinimizesCardButDragAndScanStayLocked() {
        // Ketuk logo header kartu besar = Kecilkan; drag logo tetap
        // geser; scanCompact tidak boleh toggle/drag.
        assertTrue(CloneLogic.panelHeaderLogoTapMinimizes(
                true, false, false));
        assertFalse(CloneLogic.panelHeaderLogoTapMinimizes(
                true, false, true));
        assertFalse(CloneLogic.panelHeaderLogoTapMinimizes(
                true, true, false));
        assertFalse(CloneLogic.panelHeaderLogoTapMinimizes(
                false, false, false));

        // Waiting dikecilkan hanya untuk revisi+run yang sama;
        // waiting baru tampil penuh lagi.
        assertTrue(CloneLogic.waitingPanelMinimized(
                true, 13L, 200L, 13L, 200L));
        assertFalse(CloneLogic.waitingPanelMinimized(
                true, 13L, 200L, 13L, 300L));
        assertFalse(CloneLogic.waitingPanelMinimized(
                true, 13L, 200L, 14L, 200L));
        assertFalse(CloneLogic.waitingPanelMinimized(
                false, 13L, 200L, 13L, 200L));

        // Transisi pembuatan lambat: sebelum 12 detik halaman asal
        // berarti masih membuka (jangan ketuk ulang FAB/PILIH),
        // sesudahnya baru boleh retry/waiting — sama semua speed.
        assertFalse(CloneLogic.creationTransitionSettled(1000L, 12999L));
        assertTrue(CloneLogic.creationTransitionSettled(1000L, 13000L));
        assertTrue(CloneLogic.creationTransitionSettled(0L, 1000L));

        // Subtitle login bukan tombol MASUK / DAFTAR walau sama lebar.
        assertEquals(-1, CloneLogic.emailSubmitButtonScore(
                "Masuk atau daftar menggunakan email untuk mengakses akun Anda.",
                "", false, false, 640));
        assertTrue(CloneLogic.emailSubmitButtonScore(
                "MASUK / DAFTAR", "x:id/btn_login_register",
                true, true, 640)
                > CloneLogic.emailSubmitButtonScore(
                        "Masuk / Daftar", "", true, true, 640));
    }

    @Test
    public void panelWaitingButtonTouchSurvivesScrollInterceptJitterOnce() {
        // Reproduksi cloud 2.0.51: tombol Periksa ulang di kartu
        // waiting ScrollView tampak tertekan/pucat, tetapi click tidak
        // pernah sampai handler dan tidak ada TsumaControl/TsumaScan.
        // Tombol/kolom wajib mengklaim stream sejak DOWN; teks/header
        // tetap jalur drag/scroll panel seperti sebelumnya.
        assertTrue(CloneLogic.panelButtonClaimsTouchStream(true, false));
        assertTrue(CloneLogic.panelButtonClaimsTouchStream(false, true));
        assertFalse(CloneLogic.panelButtonClaimsTouchStream(false, false));

        // Tap cloud dengan jitter melewati touch-slop ScrollView tetapi
        // masih dalam toleransi 28dp (56px pada density 2) tetap satu
        // pilihan saat UP, termasuk Berhenti dengan keputusan sama.
        assertTrue(CloneLogic.panelButtonTapWithinTolerance(20f, 20f, 56));
        assertTrue(CloneLogic.panelButtonFallbackClick(
                true, true, false, false));
        // DOWN yang sama tidak boleh klik dua kali; tanpa DOWN tidak
        // ada auto-resume; drag jauh adalah scroll, bukan pilihan.
        assertFalse(CloneLogic.panelButtonFallbackClick(
                true, true, true, false));
        assertFalse(CloneLogic.panelButtonFallbackClick(
                false, true, false, false));
        assertFalse(CloneLogic.panelButtonTapWithinTolerance(0f, 80f, 56));
        assertFalse(CloneLogic.panelButtonFallbackClick(
                true, false, false, true));

        // Pilihan segar sesudah DOWN diterima bind+tick; revisi basi
        // tetap ditolak dan Berhenti run aktif tetap tersedia.
        assertEquals(CloneLogic.WAITING_CHOICE_ACCEPT_BIND_START,
                CloneLogic.waitingChoiceDecision(13L, 13L, 12L,
                        true, true, 200L, 200L, true));
        assertEquals(CloneLogic.WAITING_CHOICE_REJECT_STALE,
                CloneLogic.waitingChoiceDecision(13L, 13L, 12L,
                        true, true, 100L, 200L, true));
        assertEquals(CloneLogic.CONTROL_STOP,
                CloneLogic.controlDecisionForRun(true, true, true,
                        CloneLogic.CONTROL_STOP, 13L, 13L, 12L));
    }

    @Test
    public void genericResumeRoutesOnlyToGenericWaitingChoices() {
        assertTrue(CloneLogic.resumeRoutesToWaitingChoice("generic"));
        assertTrue(CloneLogic.resumeRoutesToWaitingChoice("retry"));
        assertTrue(CloneLogic.resumeRoutesToWaitingChoice("verify"));
        assertTrue(CloneLogic.resumeRoutesToWaitingChoice("verify-clone"));
        assertTrue(CloneLogic.resumeRoutesToWaitingChoice(""));
        // Lanjut generik tidak boleh diam-diam berarti lewati nomor atau
        // memakai saran manual.
        assertFalse(CloneLogic.resumeRoutesToWaitingChoice("skip"));
        assertFalse(CloneLogic.resumeRoutesToWaitingChoice("verify-skip"));
        assertTrue(CloneLogic.resumeRoutesToWaitingChoice("fill-pass"));
        assertFalse(CloneLogic.resumeRoutesToWaitingChoice("manual"));
    }

    @Test
    public void tombstonedJobNeverRestores() {
        for (boolean first : new boolean[]{false, true}) {
            for (boolean waiting : new boolean[]{false, true}) {
                for (boolean paused : new boolean[]{false, true}) {
                    assertEquals(CloneLogic.RESTORE_NEVER,
                            CloneLogic.restoreDecisionForRun(first, waiting,
                                    paused, true, 1000L, 12L, 12L));
                }
            }
        }
        assertEquals(CloneLogic.RESTORE_NEVER,
                CloneLogic.restoreDecisionForRun(false, false, true, true,
                        1000L, 0L, 12L));
        assertEquals(CloneLogic.RESTORE_RUN,
                CloneLogic.restoreDecisionForRun(false, false, true, true,
                        1000L, 13L, 12L));
    }

    @Test
    public void restoreUnknownAgeAsksUser() {
        assertEquals(CloneLogic.RESTORE_ASK_USER,
                CloneLogic.restoreDecision(false, false, false, false, -1L));
        assertEquals(CloneLogic.RESTORE_ASK_USER,
                CloneLogic.restoreDecision(false, false, true, true, -1L));
    }

    @Test
    public void stoppedTargetAppearingLaterIsFlagged() {
        assertTrue(CloneLogic.stoppedTargetObserved(11,
                CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, set(1, 10, 11)));
        assertFalse(CloneLogic.stoppedTargetObserved(11,
                CloneLogic.CLONE_INTENT_CONFIRM_SENT, set(1, 10, 11)));
        assertFalse(CloneLogic.stoppedTargetObserved(11,
                CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED, set(1, 10)));
    }

    @Test
    public void confirmRequiresSameJobAndNoTombstone() {
        assertTrue(CloneLogic.cloneConfirmAllowedForRun(
                "VMOSCloud", 11, false, 7L, 7L, true, false, false,
                12L, 12L, 11L));
        assertFalse(CloneLogic.cloneConfirmAllowedForRun(
                "VMOSCloud", 11, false, 7L, 7L, true, false, false,
                11L, 12L, 11L));
        assertFalse(CloneLogic.cloneConfirmAllowedForRun(
                "VMOSCloud", 11, false, 0L, 0L, true, false, false,
                0L, 0L, 0L));
        assertFalse(CloneLogic.canPersistEngineRun(12L, 12L, 12L, 7L, 7L));
        assertTrue(CloneLogic.canPersistEngineRun(13L, 13L, 12L, 7L, 7L));
    }

    @Test
    public void controlMatrixWaitingAndInvalidRequests() {
        assertEquals(CloneLogic.CONTROL_PAUSE, CloneLogic.controlDecision(
                true, false, true, CloneLogic.CONTROL_PAUSE));
        assertEquals(CloneLogic.CONTROL_NONE, CloneLogic.controlDecision(
                true, false, false, 99));
        assertEquals(CloneLogic.CONTROL_NONE, CloneLogic.controlDecision(
                false, false, false, CloneLogic.CONTROL_RESUME));
    }

    @Test
    public void job2DialogMeaningWinsOverRootPackage() {
        // Izin notifikasi VMOS: sekali atau dua kali, maknanya sama.
        assertEquals(CloneLogic.DialogKind.VMOS_NOTIFICATION,
                CloneLogic.classifyDialog(false, false, false, true,
                        false, true, false, false));
        assertEquals(CloneLogic.DialogKind.VMOS_NOTIFICATION,
                CloneLogic.classifyDialog(false, true, false, true,
                        false, true, false, false));
        // Kebijakan sesudah clone exact: Setuju walau root Clone App.
        assertEquals(CloneLogic.DialogKind.VMOS_POLICY,
                CloneLogic.classifyDialog(false, true, false, false,
                        false, true, true, true));
        // Di luar konteks exact, kebijakan Clone App tetap Batal.
        assertEquals(CloneLogic.DialogKind.CLONE_POLICY_CANCEL,
                CloneLogic.classifyDialog(false, true, false, false,
                        false, false, true, true));
    }

    @Test
    public void systemDialogCloneMentionIsExact() {
        assertEquals(Integer.valueOf(11), CloneLogic.cloneNumberMentioned(
                "Izinkan VMOSCloud11 mengirimkan notifikasi kepada Anda?"));
        assertEquals(null, CloneLogic.cloneNumberMentioned(
                "Izinkan VMOSCloud011 mengirimkan notifikasi?"));
        assertEquals(null, CloneLogic.cloneNumberMentioned("VMOSCloud"));
    }

    @Test
    public void notificationPermissionMeaningIgnoresRootPackage() {
        // Dialog sistem exact VMOSCloud13 (root dapat Clone App/guest/
        // android/permissioncontroller; classifier tidak menerima root).
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_HANDLE,
                CloneLogic.notificationPermissionDecision(
                        "Izinkan VMOSCloud13 mengirimkan notifikasi "
                                + "kepada Anda?\nIzinkan\nNanti saja",
                        true, true, true, false, 13));
        // Nomor lain tidak pernah diketuk.
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_WRONG_CLONE,
                CloneLogic.notificationPermissionDecision(
                        "Izinkan VMOSCloud12 mengirimkan notifikasi "
                                + "kepada Anda?\nIzinkan\nNanti saja",
                        true, true, true, false, 13));
        // Dialog in-app kedua dengan makna sama.
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_HANDLE,
                CloneLogic.notificationPermissionDecision(
                        "Izin Notifikasi\nAgar Anda dapat menerima "
                                + "notifikasi terbaru, kami perlu "
                                + "mengaktifkan izin notifikasi untuk "
                                + "aplikasi ini\nNanti saja\nIzinkan",
                        true, true, true, false, 13));
        // Kebijakan bukan izin notifikasi walau tombolnya berpasangan.
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_NONE,
                CloneLogic.notificationPermissionDecision(
                        "Kebijakan Layanan dan Kebijakan Privasi\n"
                                + "Perjanjian Pengguna\nBatal\nSetuju",
                        true, true, true, false, 13));
        // Kode/captcha bukan izin notifikasi.
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_NONE,
                CloneLogic.notificationPermissionDecision(
                        "Izinkan notifikasi?\nMasukkan kode verifikasi\n"
                                + "Izinkan\nNanti saja",
                        true, true, true, false, 13));
        // Dialog asing tanpa makna izin+notifikasi, dan teks sama di
        // luar konteks exact/jendela tepercaya, tidak diketuk.
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_NONE,
                CloneLogic.notificationPermissionDecision(
                        "Hapus berkas ini?\nIzinkan\nNanti saja",
                        true, true, true, false, 13));
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_NONE,
                CloneLogic.notificationPermissionDecision(
                        "Izinkan VMOSCloud13 mengirimkan notifikasi "
                                + "kepada Anda?\nIzinkan\nNanti saja",
                        true, true, false, false, 13));
        // Pasangan tombol wajib lengkap.
        assertEquals(CloneLogic.NOTIFICATION_PERMISSION_NONE,
                CloneLogic.notificationPermissionDecision(
                        "Izinkan VMOSCloud13 mengirimkan notifikasi?",
                        true, false, true, false, 13));
    }

    @Test
    public void normalCodeChoicesAreNotLoginErrors() {
        assertFalse(CloneLogic.loginErrorText("Masuk dengan Kode Verifikasi"));
        assertFalse(CloneLogic.loginErrorText("Dapatkan kode"));
        assertFalse(CloneLogic.loginErrorText("Kode verifikasi"));
        assertTrue(CloneLogic.loginErrorText("Kode verifikasi salah"));
        // Prompt kode adalah waiting khusus selesai-periksa/lewati
        // (audit 2.0.78), bukan error; kode salah tetap error.
        assertFalse(CloneLogic.loginErrorText("Masukkan kode verifikasi"));
        assertTrue(CloneLogic.verificationCodePromptText(
                "Masukkan kode verifikasi"));
        assertTrue(CloneLogic.loginErrorText("Kata sandi salah"));
        assertTrue(CloneLogic.loginErrorText("Captcha diperlukan"));
        // Captcha cabang khusus minta Joshua selesaikan, bukan
        // error/skip; pilihan normal kode tetap bukan captcha.
        assertTrue(CloneLogic.captchaText("Drag to complete the puzzle"));
        assertTrue(CloneLogic.captchaText("refresh-captcha"));
        assertTrue(CloneLogic.captchaText("Captcha diperlukan"));
        assertFalse(CloneLogic.captchaText("Masuk dengan Kode Verifikasi"));
        assertFalse(CloneLogic.captchaText("Dapatkan kode"));
        assertEquals("Sudah kuselesaikan, periksa ya",
                CloneLogic.waitingPrimaryChoiceLabel("captcha"));
        assertFalse(CloneLogic.resumeRoutesToWaitingChoice("captcha"));
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_SKIP,
                CloneLogic.passwordWaitingChoiceRoute(
                        "captcha", "lewati", false, false,
                        false, false, false, false, false, false));
    }

    @Test
    public void vmosHomeAfterSubmitBeatsStaleErrorButNotCaptcha() {
        // Fixture cloud 2.0.33: VMOSCloud15 beranda "Senang bertemu
        // denganmu" tampil, tetapi waiting lama berkata ada pesan
        // error dan menawarkan Lewati. Home exact sesudah submit
        // adalah selesai walau teks error lama ikut terbaca.
        assertTrue(CloneLogic.vmosHomeGreetingText(
                "Senang bertemu denganmu"));
        assertTrue(CloneLogic.loginErrorText("Kata sandi salah"));
        assertTrue(CloneLogic.vmosHomeEvidence(true, 0, false, false));
        assertEquals(CloneLogic.HOME_COMPLETION_DONE,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        true, false, false, false));
        assertEquals(CloneLogic.HOME_COMPLETION_DONE,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, true, false, false));
        // Captcha yang masih tampil tetap waiting captcha, dan
        // halaman auth/grid bukan home selesai.
        assertEquals(CloneLogic.HOME_COMPLETION_NONE,
                CloneLogic.homeCompletionDecision(
                        true, true, true, false, false,
                        true, true, false, false));
        assertEquals(CloneLogic.HOME_COMPLETION_NONE,
                CloneLogic.homeCompletionDecision(
                        true, true, false, true, false,
                        true, true, false, false));
        assertEquals(CloneLogic.HOME_COMPLETION_NONE,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, true,
                        true, true, false, false));
        // Sudah masuk langsung tanpa submit: email cocok selesai,
        // tanpa bukti akun tanya dulu, bukan error/skip otomatis.
        assertEquals(CloneLogic.HOME_COMPLETION_DONE,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, false, true, false));
        assertEquals(CloneLogic.HOME_COMPLETION_ASK,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, false, false, false));
        // Satu penanda saja / sapaan bersama kolom auth bukan home.
        assertFalse(CloneLogic.vmosHomeEvidence(false, 1, false, false));
        assertTrue(CloneLogic.vmosHomeEvidence(false, 2, false, false));
        assertFalse(CloneLogic.vmosHomeEvidence(true, 2, true, false));
        assertFalse(CloneLogic.vmosHomeEvidence(true, 2, false, true));
        assertTrue(CloneLogic.vmosHomeMarkerText("Beranda"));
        assertFalse(CloneLogic.vmosHomeMarkerText("Temukan"));
    }

    @Test
    public void emailCapitalisationAndKeyboardSubmitRules() {
        assertTrue(CloneLogic.emailTextMatches(
                "Jinasiimah@gmail.com", "jinasiimah@gmail.com"));
        assertFalse(CloneLogic.emailTextMatches(
                "lain@gmail.com", "jinasiimah@gmail.com"));
        // Fixture cloud 2.0.32 exact: target benar Jinasiimah, kolom
        // Jcnasccmah@gmacl.com (semua i -> c) wajib mismatch/repair,
        // tidak boleh submit dan tidak dianggap akun lain/skip.
        assertFalse(CloneLogic.emailTextMatches(
                "Jcnasccmah@gmacl.com", "Jinasiimah@gmail.com"));
        assertTrue(CloneLogic.emailCorruptedTarget(
                "Jcnasccmah@gmacl.com", "Jinasiimah@gmail.com"));
        assertFalse(CloneLogic.emailCorruptedTarget(
                "lain@gmail.com", "Jinasiimah@gmail.com"));
        assertFalse(CloneLogic.emailCorruptedTarget(
                "Jinasiimah@gmail.com", "Jinasiimah@gmail.com"));
        assertEquals(CloneLogic.EMAIL_SUBMIT_READY,
                CloneLogic.emailSubmitDecision(true, true, 0));
        assertEquals(CloneLogic.EMAIL_SUBMIT_REPAIR,
                CloneLogic.emailSubmitDecision(true, false, 0));
        assertEquals(CloneLogic.EMAIL_SUBMIT_REPAIR,
                CloneLogic.emailSubmitDecision(true, false, 1));
        assertEquals(CloneLogic.EMAIL_SUBMIT_WAIT,
                CloneLogic.emailSubmitDecision(true, false, 2));
        assertEquals(CloneLogic.EMAIL_SUBMIT_WAIT,
                CloneLogic.emailSubmitDecision(false, false, 0));
        assertTrue(CloneLogic.submitButtonUsable(
                true, true, 781, 861, true, 880));
        assertFalse(CloneLogic.submitButtonUsable(
                true, true, 781, 900, true, 880));
        assertTrue(CloneLogic.submitButtonUsable(
                true, true, 545, 641, false, 0));
        assertFalse(CloneLogic.submitButtonUsable(
                true, false, 545, 641, false, 0));
    }

    @Test
    public void emailExactLatchSequenceSubmitsWithoutRefill() {
        // Pasangan generik apa pun, bukan email tes: exact terbukti
        // sekali -> keyboard buka/tutup -> submit. Snapshot kolom
        // sesaat tidak terbaca sesudah latch tetap READY, bukan
        // kembali focus/fill/paste.
        String paired = "pemilik.lain+clone17@example.net";
        boolean latch = CloneLogic.emailTextMatches(paired, paired);
        assertTrue(latch);
        assertEquals(CloneLogic.EMAIL_SUBMIT_READY,
                CloneLogic.emailLatchDecision(latch, true, true, 0));
        assertTrue(CloneLogic.submitButtonUsable(
                true, true, 781, 861, true, 880));
        assertEquals(CloneLogic.EMAIL_SUBMIT_READY,
                CloneLogic.emailLatchDecision(latch, false, false, 0));
        assertTrue(CloneLogic.submitButtonUsable(
                true, true, 544, 648, false, 0));
        assertEquals(CloneLogic.EMAIL_SUBMIT_READY,
                CloneLogic.emailLatchDecision(latch, true, true, 0));

        // Duplikat placeholder basi tidak boleh mengalahkan kolom
        // exact: placeholder menang hint, exact menang isi.
        int placeholderScore = CloneLogic.emailFieldScore(
                true, true, true, false, true, false, false);
        int exactScore = CloneLogic.emailFieldScore(
                true, false, true, true, true, true, true);
        int otherScore = CloneLogic.emailFieldScore(
                true, false, true, false, true, false, true);
        assertTrue(exactScore > placeholderScore);
        assertTrue(otherScore > placeholderScore);
        assertTrue(exactScore > otherScore);

        // Tanpa latch kolom hilang tetap ditahan. Mismatch nyata
        // membatalkan latch dan hanya diperbaiki terbatas.
        assertEquals(CloneLogic.EMAIL_SUBMIT_WAIT,
                CloneLogic.emailLatchDecision(false, false, false, 0));
        assertEquals(CloneLogic.EMAIL_SUBMIT_REPAIR,
                CloneLogic.emailLatchDecision(true, true, false, 0));
        assertEquals(CloneLogic.EMAIL_SUBMIT_REPAIR,
                CloneLogic.emailLatchDecision(false, true, false, 1));
        assertEquals(CloneLogic.EMAIL_SUBMIT_WAIT,
                CloneLogic.emailLatchDecision(false, true, false, 2));
    }

    @Test
    public void imperativeFillSequenceSetTextTrueAndFalse() {
        // Urutan rujukan yang diterapkan generik (email pasangan apa
        // pun/password): focus sekali -> direct set-text penuh sekali
        // -> verifikasi -> latch exact/masked -> submit sekali.
        assertEquals(CloneLogic.FILL_DECISION_FOCUS_ONCE,
                CloneLogic.fillDispatchDecision(false, false,
                        false, false,
                        CloneLogic.FILL_PHASE_START, false, false));
        // Sesudah satu focus attempt, tidak focus lagi walau snapshot
        // belum menandai focused; langsung set-text penuh.
        assertEquals(CloneLogic.FILL_DECISION_SET_TEXT_ONCE,
                CloneLogic.fillDispatchDecision(false, false,
                        false, true,
                        CloneLogic.FILL_PHASE_START, false, false));
        // Kolom yang sudah fokus sejak awal juga langsung set-text.
        assertEquals(CloneLogic.FILL_DECISION_SET_TEXT_ONCE,
                CloneLogic.fillDispatchDecision(false, false,
                        true, false,
                        CloneLogic.FILL_PHASE_START, false, false));

        // Set-text true: tunggu verifikasi; exact/masked menjadi
        // latch DONE. Snapshot sesaat sesudah latch tetap DONE,
        // jadi tidak ada refocus/repaste sebelum submit.
        assertEquals(CloneLogic.FILL_DECISION_VERIFY_WAIT,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_SET_TEXT_VERIFY,
                        true, false));
        assertEquals(CloneLogic.FILL_DECISION_DONE,
                CloneLogic.fillDispatchDecision(false, true,
                        true, true,
                        CloneLogic.FILL_PHASE_SET_TEXT_VERIFY,
                        true, false));
        assertEquals(CloneLogic.FILL_DECISION_DONE,
                CloneLogic.fillDispatchDecision(true, false,
                        false, true,
                        CloneLogic.FILL_PHASE_SET_TEXT_VERIFY,
                        true, true));
        // Set-text true tetapi mismatch sesudah verifikasi: gagal
        // berkode/waiting, bukan clipboard dan bukan loop.
        assertEquals(CloneLogic.FILL_DECISION_FAILED_CODED,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_SET_TEXT_VERIFY,
                        true, true));

        // Set-text false: verifikasi dulu (virtualisasi bisa saja
        // sudah memasukkan teks), baru clipboard+ACTION_PASTE sekali.
        assertEquals(CloneLogic.FILL_DECISION_VERIFY_WAIT,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_SET_TEXT_VERIFY,
                        false, false));
        assertEquals(CloneLogic.FILL_DECISION_CLIPBOARD_PASTE_ONCE,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_SET_TEXT_VERIFY,
                        false, true));
        assertEquals(CloneLogic.FILL_DECISION_VERIFY_WAIT,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_PASTE_VERIFY,
                        false, false));
        assertEquals(CloneLogic.FILL_DECISION_DONE,
                CloneLogic.fillDispatchDecision(true, false,
                        false, true,
                        CloneLogic.FILL_PHASE_PASTE_VERIFY,
                        false, true));
        // Paste mismatch sesudah verifikasi berhenti berkode; fase
        // selesai tidak pernah membuka focus/set-text/paste lagi.
        assertEquals(CloneLogic.FILL_DECISION_FAILED_CODED,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_PASTE_VERIFY,
                        false, true));
        assertEquals(CloneLogic.FILL_DECISION_FAILED_CODED,
                CloneLogic.fillDispatchDecision(false, false,
                        false, false,
                        CloneLogic.FILL_PHASE_FINISHED, false, true));
    }

    @Test
    public void fillVerificationWindowIsTimeBasedNotTickCount() {
        // Snapshot placeholder basi 2-3 tick (bukti cloud 19/20)
        // belum boleh menjadi waiting/fallback. Exact/masked yang
        // muncul kapan pun selesai lewat latch; jendela ini hanya
        // menunda keputusan gagal sesudah dispatch satu kali.
        assertFalse(CloneLogic.fillVerifyReady(0L, true));
        assertFalse(CloneLogic.fillVerifyReady(2400L, true));
        assertFalse(CloneLogic.fillVerifyReady(5999L, true));
        assertTrue(CloneLogic.fillVerifyReady(6000L, true));
        assertFalse(CloneLogic.fillVerifyReady(3200L, false));
        assertFalse(CloneLogic.fillVerifyReady(7999L, false));
        assertTrue(CloneLogic.fillVerifyReady(8000L, false));
        // Selama jendela belum habis keputusan tetap VERIFY_WAIT,
        // baik set-text diterima maupun ditolak: tidak ada refill,
        // repaste, atau submit sebelum exact/masked terbukti.
        assertEquals(CloneLogic.FILL_DECISION_VERIFY_WAIT,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_SET_TEXT_VERIFY, true,
                        CloneLogic.fillVerifyReady(3200L, false)));
        assertEquals(CloneLogic.FILL_DECISION_VERIFY_WAIT,
                CloneLogic.fillDispatchDecision(false, false,
                        true, true,
                        CloneLogic.FILL_PHASE_PASTE_VERIFY, false,
                        CloneLogic.fillVerifyReady(2400L, true)));
    }

    @Test
    public void loginEmailMeaningAndSessionIgnoreRootHost() {
        // Halaman cloud VMOSCloud13: placeholder email + MASUK/DAFTAR +
        // checkbox/Google/Facebook/kepala VMOS adalah makna email sah,
        // walau judulnya bukan "Masuk ke akun" dan root-nya host.
        assertTrue(CloneLogic.loginEmailMeaning(true, true, 4));
        assertTrue(CloneLogic.loginEmailMeaning(true, true, 2));
        assertFalse(CloneLogic.loginEmailMeaning(true, true, 1));
        assertFalse(CloneLogic.loginEmailMeaning(true, false, 4));
        assertFalse(CloneLogic.loginEmailMeaning(false, true, 4));
        assertTrue(CloneLogic.loginPasswordMeaning(true, true, 1));
        assertFalse(CloneLogic.loginPasswordMeaning(true, true, 0));

        String guest = "com.geniuscloud.overseasplatform";
        String clone = "com.pengyou.cloneapp";
        // Node guest dengan root host, dan node host dengan guest
        // terikat, sama-sama sesi clone exact yang sedang dikerjakan.
        assertTrue(CloneLogic.loginSessionAdoptable(
                guest, guest, clone, true, "id.tsuma.assistant2", clone));
        assertTrue(CloneLogic.loginSessionAdoptable(
                clone, guest, clone, true, "id.tsuma.assistant2", clone));
        assertTrue(CloneLogic.loginSessionAdoptable(
                guest, "", clone, true, "id.tsuma.assistant2", clone));
        // Package asing berbeda dari guest terikat tidak diadopsi, dan
        // host/login lama di luar konteks exact tidak diadopsi.
        assertFalse(CloneLogic.loginSessionAdoptable(
                "com.example.other", guest, clone, true,
                "id.tsuma.assistant2", clone));
        assertFalse(CloneLogic.loginSessionAdoptable(
                clone, guest, clone, false, "id.tsuma.assistant2", clone));
        assertFalse(CloneLogic.loginSessionAdoptable(
                guest, "", guest, false, "id.tsuma.assistant2", clone));
        assertFalse(CloneLogic.loginSessionAdoptable(
                "android", guest, "android", true,
                "id.tsuma.assistant2", clone));
    }

    @Test
    public void passwordFieldCandidateAndMaskedProof() {
        // Field manual [68,437][616,517] di layar 720, density 2:
        // EditText editable+password menang atas label/wrapper
        // berteks sama yang terbaca lebih dulu.
        int field = CloneLogic.passwordFieldScore(true, true, true,
                false, true, true, true, 548, 80, 720, 2f);
        int wrapper = CloneLogic.passwordFieldScore(false, false, false,
                true, true, true, true, 640, 104, 720, 2f);
        int label = CloneLogic.passwordFieldScore(false, false, false,
                false, true, true, true, 287, 33, 720, 2f);
        assertTrue(field > wrapper);
        assertEquals(-1, label);
        assertEquals(-1, CloneLogic.passwordFieldScore(true, true, true,
                false, true, false, true, 548, 80, 720, 2f));

        // Masked sepanjang kata sandi adalah bukti; masked beda
        // panjang hanya sesudah dispatch penuh kita diterima sistem,
        // bukan dari titik sisa prefix/placeholder.
        assertTrue(CloneLogic.passwordMaskedFilled("••••••••", 8, false));
        assertFalse(CloneLogic.passwordMaskedFilled("••••", 8, false));
        assertTrue(CloneLogic.passwordMaskedFilled("••••", 8, true));
        assertFalse(CloneLogic.passwordMaskedFilled(
                "Masukkan kata sandi Anda", 8, true));
        assertFalse(CloneLogic.passwordMaskedFilled("", 8, true));
        assertFalse(CloneLogic.passwordMaskedFilled("abcd••••", 8, true));
    }

    @Test
    public void passwordPartialProgressIsNeverClearedOrSubmitted() {
        // Belum mulai: titik lama boleh dikosongkan sekali.
        assertFalse(CloneLogic.passwordFillStarted(
                0, 0, false, false, false, false));
        assertTrue(CloneLogic.passwordClearPreexistingAllowed(
                false, 0, false));
        // Prefix parsial/dispatch penuh/verifikasi berjalan adalah
        // progres kita; tick berikut tidak boleh mengosongkannya.
        assertTrue(CloneLogic.passwordFillStarted(
                1, 3, false, true, false, false));
        assertFalse(CloneLogic.passwordClearPreexistingAllowed(
                false, 0, true));
        assertFalse(CloneLogic.passwordClearPreexistingAllowed(
                true, 0, false));
        assertFalse(CloneLogic.passwordClearPreexistingAllowed(
                false, 1, false));

        // Masked parsial belum selesai/submit. Exact masked sesudah
        // kolom terbukti kosong dan pengisian dimulai adalah selesai;
        // masked beda panjang hanya sesudah dispatch penuh diterima.
        assertFalse(CloneLogic.passwordFillDone(
                false, false, true, true));
        assertTrue(CloneLogic.passwordFillDone(
                true, false, true, true));
        assertFalse(CloneLogic.passwordFillDone(
                true, false, false, true));
        assertTrue(CloneLogic.passwordFillDone(
                true, true, false, true));
        assertFalse(CloneLogic.passwordSubmitGate(
                false, false, false, false, false));
        assertFalse(CloneLogic.passwordSubmitGate(
                true, true, false, true, false));
        assertTrue(CloneLogic.passwordSubmitGate(
                true, true, true, true, false));
        assertFalse(CloneLogic.passwordSubmitGate(
                true, true, true, true, true));

        // Snapshot placeholder pertama sesudah dispatch penuh tidak
        // langsung pindah cara; sesudah latch masked, kosong sesaat
        // ditunggu, kosong menetap diisi ulang sekali, lalu waiting.
        assertFalse(CloneLogic.passwordVerifyShouldAdvance(1, true));
        assertFalse(CloneLogic.passwordVerifyShouldAdvance(2, true));
        assertTrue(CloneLogic.passwordVerifyShouldAdvance(3, true));
        // Dispatch false pun diverifikasi dulu: virtualisasi dapat
        // memasukkan teks walau return false, jadi clipboard tidak
        // langsung menimpa snapshot yang mungkin sudah masked.
        assertFalse(CloneLogic.passwordVerifyShouldAdvance(1, false));
        assertTrue(CloneLogic.passwordVerifyShouldAdvance(3, false));
        assertEquals(CloneLogic.PASS_EMPTY_WAIT,
                CloneLogic.passwordEmptySnapshotDecision(true, 1, 0));
        assertEquals(CloneLogic.PASS_EMPTY_REFILL,
                CloneLogic.passwordEmptySnapshotDecision(true, 3, 0));
        assertEquals(CloneLogic.PASS_EMPTY_WAITING,
                CloneLogic.passwordEmptySnapshotDecision(true, 3, 1));
        assertEquals(CloneLogic.PASS_EMPTY_REFILL,
                CloneLogic.passwordEmptySnapshotDecision(false, 1, 0));
    }

    @Test
    public void passwordMaskedLatchSequenceSubmitsWithoutRefill() {
        // Belum terbukti masked: tetap tahap isi.
        assertEquals(CloneLogic.PASS_LATCH_FILL,
                CloneLogic.passwordLatchDecision(
                        false, false, false, false));
        assertEquals(CloneLogic.PASS_LATCH_FILL,
                CloneLogic.passwordLatchDecision(
                        true, true, false, false));

        // Dispatch penuh + masked terbukti -> keyboard tutup ->
        // MASUK sekali. Snapshot kosong/tidak terbaca tidak masuk
        // keputusan latch, jadi tidak ada refill/paste/focus lagi.
        assertEquals(CloneLogic.PASS_LATCH_SUBMIT,
                CloneLogic.passwordLatchDecision(
                        true, true, true, false));
        assertTrue(CloneLogic.submitButtonUsable(
                true, true, 545, 641, true, 700));
        assertEquals(CloneLogic.PASS_LATCH_SUBMIT,
                CloneLogic.passwordLatchDecision(
                        true, true, true, false));
        assertTrue(CloneLogic.passwordSubmitGate(
                true, true, true, true, false));

        // Sesudah dispatch MASUK nyata latch menjadi HOLD: tidak ada
        // submit kedua dan tidak ada pengisian ulang.
        assertEquals(CloneLogic.PASS_LATCH_HOLD,
                CloneLogic.passwordLatchDecision(
                        true, true, true, true));
        assertFalse(CloneLogic.passwordSubmitGate(
                true, true, true, true, true));
    }

    @Test
    public void snapshotWindowsAndPasswordFillReasonAreSafe() {
        String guest = "com.geniuscloud.overseasplatform";
        String clone = "com.pengyou.cloneapp";
        // Waiting root aktif dapat panel sendiri; snapshot service tetap
        // mengurutkan semua window relevan. Di login exact guest terikat
        // menang atas host grid walau host aktif/fokus/layer lebih tinggi.
        int guestScore = CloneLogic.snapshotWindowScore(guest, guest, clone,
                false, false, true, false, false, false, 0);
        int hostScore = CloneLogic.snapshotWindowScore(clone, guest, clone,
                false, false, true, false, true, true, 3);
        assertTrue(guestScore > hostScore);
        // Guest belum terikat juga sebelum host di tahap isi, sedangkan
        // tahap grid/open/find host Clone App tetap menang.
        assertTrue(CloneLogic.snapshotWindowScore(guest, "", clone,
                false, false, true, false, false, false, 0)
                > CloneLogic.snapshotWindowScore(clone, "", clone,
                        false, false, true, false, true, true, 3));
        assertTrue(CloneLogic.snapshotWindowScore(clone, "", clone,
                false, false, false, true, false, false, 0)
                > CloneLogic.snapshotWindowScore(guest, "", clone,
                        false, false, false, true, true, true, 3));
        // Dialog izin sistem selalu dibaca pertama.
        assertTrue(CloneLogic.snapshotWindowScore(
                "com.android.permissioncontroller", guest, clone,
                true, false, true, false, false, false, 0) > guestScore);
        assertEquals(-1, CloneLogic.snapshotWindowScore("", guest, clone,
                false, false, true, false, true, true, 3));

        // Node fokus hanya diterima untuk kolom yang bounds-nya sama.
        assertTrue(CloneLogic.rectsOverlap(68, 437, 616, 517,
                68, 437, 616, 517));
        assertFalse(CloneLogic.rectsOverlap(68, 437, 616, 517,
                40, 545, 680, 641));

        // Kode alasan hanya dari keadaan aksi, tanpa isi/panjang sandi.
        assertEquals(CloneLogic.FILL_REASON_SECRET_UNAVAILABLE,
                CloneLogic.passwordFillReason(false, true, true,
                        true, false, true, false, true, false, false));
        assertEquals(CloneLogic.FILL_REASON_CANDIDATE_MISSING,
                CloneLogic.passwordFillReason(true, false, false,
                        false, false, false, false, true, false, false));
        // Error berkode rujukan versi Tsuma: root dan kandidat tidak
        // editable dibedakan, lalu waiting; bukan paste sembarangan.
        assertEquals(CloneLogic.FILL_REASON_ROOT_MISSING,
                CloneLogic.passwordFillReason(true, false, false, false,
                        false, false, false, false, false, true, false,
                        false));
        assertEquals(CloneLogic.FILL_REASON_CANDIDATE_NOT_EDITABLE,
                CloneLogic.passwordFillReason(true, true, true, false,
                        true, true, false, true, false, true, false,
                        false));
        // Flag editable virtualisasi tidak terbaca tetapi dispatch
        // diterima: jangan salah label, verifikasi masked yang menilai.
        assertEquals(CloneLogic.FILL_REASON_MASKED_UNVERIFIED,
                CloneLogic.passwordFillReason(true, true, true, false,
                        true, true, true, false, false, true, false,
                        true));
        assertEquals(CloneLogic.FILL_REASON_FOCUS_FAILED,
                CloneLogic.passwordFillReason(true, true, false,
                        true, false, true, false, true, false, false));
        assertEquals(CloneLogic.FILL_REASON_SET_TEXT_REJECTED,
                CloneLogic.passwordFillReason(true, true, true,
                        true, false, false, false, true, false, false));
        assertEquals(CloneLogic.FILL_REASON_CLIPBOARD_UNAVAILABLE,
                CloneLogic.passwordFillReason(true, true, true,
                        true, false, true, false, false, false, false));
        // ACTION_PASTE langsung ditolak: tempel-gagal, bukan menu.
        assertEquals(CloneLogic.FILL_REASON_PASTE_FAILED,
                CloneLogic.passwordFillReason(true, true, true,
                        true, false, true, false, true, false, false));
        assertEquals(CloneLogic.FILL_REASON_PASTE_FAILED,
                CloneLogic.passwordFillReason(true, true, true,
                        true, false, true, false, true, true, false));
        assertEquals(CloneLogic.FILL_REASON_MASKED_UNVERIFIED,
                CloneLogic.passwordFillReason(true, true, true,
                        true, true, false, false, true, false, true));
    }

    @Test
    public void loginSettledGateCannotStaySilent() {
        assertFalse(CloneLogic.loginPageSettledDecision(1, 0L, 0L));
        assertFalse(CloneLogic.loginPageSettledDecision(2, 699L, 699L));
        assertTrue(CloneLogic.loginPageSettledDecision(2, 700L, 700L));
        // Signature bergetar (stableTicks selalu 1) tetapi makna halaman
        // yang sama tampil terus: menetap sesudah 3 detik, tidak diam
        // melewati deadline.
        assertFalse(CloneLogic.loginPageSettledDecision(1, 100L, 2999L));
        assertTrue(CloneLogic.loginPageSettledDecision(1, 100L, 3000L));
    }

    @Test
    public void loginSuccessNeedsPageChangeNotHomeMarker() {
        assertEquals(CloneLogic.LOGIN_VERIFY_SUCCESS,
                CloneLogic.loginVerifyDecision(true, false, false, true,
                        false, 2, 1500L, false));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(true, false, false, true,
                        false, 1, 1500L, false));
        assertEquals(CloneLogic.LOGIN_VERIFY_ASK,
                CloneLogic.loginVerifyDecision(true, false, true, false,
                        false, 4, 5000L, true));
        assertEquals(CloneLogic.LOGIN_VERIFY_ASK,
                CloneLogic.loginVerifyDecision(true, false, false, false,
                        false, 4, 5000L, true));
        assertEquals(CloneLogic.LOGIN_VERIFY_FAILED,
                CloneLogic.loginVerifyDecision(true, true, false, true,
                        true, 0, 100L, false));
        assertEquals(CloneLogic.LOGIN_VERIFY_ASK,
                CloneLogic.loginVerifyDecision(false, false, false, true,
                        false, 4, 5000L, false));
    }

    @Test
    public void cloud269MagicBoxUnknownNextPageIsSuccess() {
        // Cloud 2.0.69 exact: clone 24, pairing email exact, MASUK
        // tertekan, halaman sandi berubah ke VMOS Magic Box product
        // page (UNKNOWN/root host), tetapi waiting sesi belum pasti.
        // Aturan Joshua: halaman berikutnya apa pun = sukses; guest/
        // home tidak dituntut sesudah konteks exact terbukti.
        boolean magicBox = CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, true);
        assertTrue(magicBox);
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(true, false, false,
                        magicBox, false, 1, 1500L, false));
        assertEquals(CloneLogic.LOGIN_VERIFY_SUCCESS,
                CloneLogic.loginVerifyDecision(true, false, false,
                        magicBox, false, 2, 1500L, false));

        // Safeguard exact tidak dilonggarkan: tanpa konteks clone
        // exact, snapshot kosong, root sendiri/sistem, auth, grid,
        // error auth, atau MASUK belum tertekan bukan sukses.
        assertFalse(CloneLogic.loginNextPageEvidence(
                false, true, false, false, false, true));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, false, false, false, false, true));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, true, false, false, true));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, true, false, true));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, false, true, true));
        assertEquals(CloneLogic.LOGIN_VERIFY_ASK,
                CloneLogic.loginVerifyDecision(true, false, true,
                        false, false, 4, 5000L, true));
        assertEquals(CloneLogic.LOGIN_VERIFY_FAILED,
                CloneLogic.loginVerifyDecision(true, true, false,
                        false, true, 0, 100L, false));
        assertEquals(CloneLogic.LOGIN_VERIFY_ASK,
                CloneLogic.loginVerifyDecision(false, false, false,
                        magicBox, false, 4, 5000L, false));
        assertFalse(CloneLogic.passwordSubmitGate(
                true, true, true, true, true));

        // Range 23-24: sukses Magic Box nomor pertama lanjut indeks
        // nomor kedua (pemanggil reset submitted + kembali Clone App
        // + cari exact 24); sukses nomor terakhir menghabiskan antrean.
        java.util.List<Integer> queue = java.util.Arrays.asList(23, 24);
        int nextIndex = CloneLogic.job2NextQueueIndex(0, queue.size());
        assertEquals(1, nextIndex);
        assertEquals(24, (int) queue.get(nextIndex));
        assertTrue(CloneLogic.passwordSubmitGate(
                true, true, true, true, false));
        assertEquals(-1, CloneLogic.job2NextQueueIndex(1, queue.size()));
    }

    @Test
    public void emptyExactPasswordPageRoutesToFillNotVerify() {
        // Resume VMOSCloud13: halaman exact, email cocok, placeholder
        // kosong, tetapi flag submitted persisten basi. Wajib isi dulu.
        assertTrue(CloneLogic.passwordFieldEmpty("Masukkan kata sandi Anda"));
        assertTrue(CloneLogic.passwordFieldEmpty(""));
        assertTrue(CloneLogic.passwordFieldEmpty(null));
        assertFalse(CloneLogic.passwordFieldEmpty("••••••••"));
        assertEquals(CloneLogic.PASS_ROUTE_FILL,
                CloneLogic.passwordResumeRoute(true, true, true, true, false));
        assertEquals(CloneLogic.PASS_ROUTE_FILL,
                CloneLogic.passwordResumeRoute(false, true, true, true, false));
        // Sesudah flag basi dibersihkan dan MASUK nyata tertekan,
        // halaman kosong yang menetap adalah verifikasi gagal/skip,
        // bukan isi+tekan berulang.
        assertEquals(CloneLogic.PASS_ROUTE_VERIFY,
                CloneLogic.passwordResumeRoute(true, true, true, true, true));
        // Kolom terisi masked + submitted: verifikasi perubahan halaman.
        assertEquals(CloneLogic.PASS_ROUTE_VERIFY,
                CloneLogic.passwordResumeRoute(true, true, true, false, false));
        // Email lain / bukan halaman exact: jangan isi, jangan verify
        // dari bukti ini.
        assertEquals(CloneLogic.PASS_ROUTE_HOLD,
                CloneLogic.passwordResumeRoute(false, true, false, true, false));
        assertEquals(CloneLogic.PASS_ROUTE_HOLD,
                CloneLogic.passwordResumeRoute(false, false, true, true, false));
        // Submitted tanpa halaman kata sandi exact tetap verifikasi
        // halaman berikutnya (sukses = berubah, bukan penanda beranda).
        assertEquals(CloneLogic.PASS_ROUTE_VERIFY,
                CloneLogic.passwordResumeRoute(true, false, false, false, false));
    }

    @Test
    public void oldVerifySkipWaitingRoutesToFillNotSkip() {
        // Kegagalan cloud 2.0.22: waiting lama ber-kind skip dan
        // berlabel Lewati, tetapi halaman exact beremail cocok dan
        // kolom kosong. Pilihan utama wajib isi kata sandi.
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_FILL,
                CloneLogic.passwordWaitingChoiceRoute(
                        "skip", "lanjut", true, true,
                        true, true, true, false, false, true));
        assertEquals("Isi kata sandi ya, Tsuma",
                CloneLogic.waitingPrimaryChoiceLabel("fill-pass"));
        // Tanpa bukti MASUK nyata + halaman menetap, verifikasi
        // tidak boleh skip dari Lanjut; baca halaman lagi.
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_READ,
                CloneLogic.passwordWaitingChoiceRoute(
                        "verify-skip", "lanjut", true, false,
                        false, false, false, false, false, true));
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_READ,
                CloneLogic.passwordWaitingChoiceRoute(
                        "skip", "lanjut", true, true,
                        false, false, false, false, false, false));
        // Sesudah dispatch MASUK nyata dan halaman masuk menetap,
        // skip verifikasi sah. Kolom kosong sesudah flag basi
        // dibersihkan juga tidak diisi berulang.
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_SKIP,
                CloneLogic.passwordWaitingChoiceRoute(
                        "verify-skip", "lanjut", true, true,
                        true, true, true, false, true, true));
        assertEquals("Lewati nomor ini",
                CloneLogic.waitingPrimaryChoiceLabel("verify-skip"));
        // Skip eksplisit terpisah dari fill-pass tetap dihormati,
        // sedangkan error/email lain tidak diisi dari pilihan utama.
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_SKIP,
                CloneLogic.passwordWaitingChoiceRoute(
                        "fill-pass", "lewati", false, false,
                        true, true, true, false, false, true));
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_READ,
                CloneLogic.passwordWaitingChoiceRoute(
                        "fill-pass", "lanjut", false, false,
                        true, true, true, true, false, true));
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_READ,
                CloneLogic.passwordWaitingChoiceRoute(
                        "fill-pass", "lanjut", false, false,
                        true, false, true, false, false, true));
    }

    @Test
    public void exactCloneCellTapMustStayInCellAboveLabel() {
        assertTrue(CloneLogic.exactCloneTapAcceptable(
                12, 836, 168, 900, 12, 700, 168, 900,
                90, 770, 720, 1280));
        assertFalse(CloneLogic.exactCloneTapAcceptable(
                12, 836, 168, 900, 12, 700, 168, 900,
                270, 770, 720, 1280));
        assertFalse(CloneLogic.exactCloneTapAcceptable(
                12, 836, 168, 900, 0, 700, 720, 900,
                90, 770, 720, 1280));
        assertFalse(CloneLogic.exactCloneTapAcceptable(
                12, 1150, 168, 1214, 12, 1014, 168, 1214,
                90, 1080, 720, 1280));
    }


    @Test
    public void polestarHostStrongWhileOwnPanelActiveAndPengyouRegression() {
        String own = "id.tsuma.assistant2";
        String polestar = CloneLogic.CLONE_PACKAGE_POLESTAR;
        String pengyou = CloneLogic.CLONE_PACKAGE_PENGYOU;

        // Diagnostik cloud 2.0.47: Clone App polestar jendela penuh
        // tetapi tidak aktif/fokus, panel Tsuma aktif/fokus. Panel
        // sendiri tidak pernah kandidat host walau teksnya menyebut
        // Clone App/VMOSCloud; makna grid polestar membuktikan host.
        assertFalse(CloneLogic.cloneHostCandidateAcceptable(own, own));
        assertFalse(CloneLogic.cloneHostCandidateAcceptable(
                "com.android.systemui", own));
        assertFalse(CloneLogic.cloneHostCandidateAcceptable(
                "com.google.android.inputmethod.latin", own));
        assertFalse(CloneLogic.cloneHostCandidateAcceptable(
                "com.android.permissioncontroller", own));
        assertFalse(CloneLogic.cloneHostCandidateAcceptable(
                "android", own));
        assertEquals(CloneLogic.CLONE_HOST_NONE,
                CloneLogic.cloneHostEvidence(own, own,
                        true, true, true, 23, true, true, true, true,
                        true, true, false, false, false, false, false,
                        false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        true, true, true, 23, true, true, true, true,
                        true, true, false, false, false, false, false,
                        false, false, false, false));
        // Varian lama pengyou tetap kuat dari makna yang sama.
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(pengyou, own,
                        true, true, true, 23, true, true, true, true,
                        true, true, false, false, false, false, false,
                        false, false, false, false));

        // Urutan snapshot tahap grid: host penuh tidak aktif menang
        // atas aplikasi lain aktif; dialog izin tetap pertama; pada
        // login exact guest terikat tetap sebelum host.
        int hostScore = CloneLogic.snapshotWindowScore(polestar, "",
                polestar, false, false, false, true, false, false, 0);
        int otherScore = CloneLogic.snapshotWindowScore(
                "com.example.other", "", polestar,
                false, false, false, true, true, true, 3);
        assertTrue(hostScore > otherScore);
        assertTrue(CloneLogic.snapshotWindowScore(
                "com.android.permissioncontroller", "", polestar,
                true, false, false, true, false, false, 0) > hostScore);
        String guest = "com.geniuscloud.overseasplatform";
        assertTrue(CloneLogic.snapshotWindowScore(guest, guest, polestar,
                false, false, true, false, false, false, 0)
                > CloneLogic.snapshotWindowScore(polestar, guest, polestar,
                        false, false, true, false, true, true, 3));

        // Id struktur suffix yang sama diterima untuk polestar;
        // FAB game tetap bukan FAB buat clone.
        assertTrue(CloneLogic.cloneScrollableGridEvidence(
                "com.polestar.cloneapp:id/recyclerView",
                "android.widget.GridView", true,
                0, 150, 720, 1098, 720, 1280));
        assertTrue(CloneLogic.cloneCreateFabEvidence(
                "com.polestar.cloneapp:id/iv_btn_create",
                "android.widget.ImageView", true,
                548, 888, 660, 1000, 720, 1280, 2f));
        assertFalse(CloneLogic.cloneCreateFabEvidence(
                "com.polestar.cloneapp:id/iv_btn_game",
                "android.widget.ImageView", true,
                548, 1038, 660, 1150, 720, 1280, 2f));
    }

    @Test
    public void cloneHostEvidenceFewManyWeakAndDerivativePages() {
        String own = "id.tsuma.assistant2";
        String polestar = CloneLogic.CLONE_PACKAGE_POLESTAR;

        // Sedikit: basic saja dengan kontrol grid lengkap, basic+1,
        // dan basic+3 sama-sama host kuat. Banyak tergulir tanpa
        // basic terlihat juga kuat dari nomor+Tambah+Cari.
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        true, true, true, 0, true, true, true, true,
                        true, true, false, false, false, false, false,
                        false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, true, 1, true, true, true, true,
                        false, false, false, false, false, false, false,
                        false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, true, 3, true, false, true, true,
                        false, false, false, false, false, false, false,
                        false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, false, 23, true, true, true, true,
                        true, false, false, false, false, false, false,
                        false, false, false, false));

        // Sinyal lemah tidak membuktikan host kuat: package dikenal
        // saja, judul saja, basic saja, dan label nomor saja.
        assertEquals(CloneLogic.CLONE_HOST_NONE,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, false, 0, false, false, false,
                        false, false, false, false, false, false, false,
                        false, false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_NONE,
                CloneLogic.cloneHostEvidence(polestar, own,
                        true, false, false, 0, false, false, false,
                        false, false, false, false, false, false, false,
                        false, false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_NONE,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, true, 0, false, false, false,
                        false, false, false, false, false, false, false,
                        false, false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_NONE,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, false, 3, false, false, false,
                        false, false, false, false, false, false, false,
                        false, false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_PROVISIONAL,
                CloneLogic.cloneHostEvidence(polestar, own,
                        true, true, false, 0, false, false, false,
                        false, false, false, false, false, false, false,
                        false, false, false, false, false));

        // Pilih APP/Edit/tab salah membuktikan host dari maknanya,
        // tetapi pasangan/judul turunan sendirian hanya provisional.
        assertEquals(CloneLogic.CLONE_HOST_PROVISIONAL,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, true, 0, false, false, false,
                        false, false, false, false, true, false, false,
                        false, false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, true, 0, false, false, false,
                        false, false, false, true, true, false, false,
                        false, false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_PROVISIONAL,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, false, 0, false, false, false,
                        false, false, false, false, false, true, false,
                        false, false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        false, false, false, 0, false, false, false,
                        false, false, false, false, false, true, true,
                        true, true, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(polestar, own,
                        true, false, false, 0, false, false, false,
                        true, false, false, false, false, false, false,
                        false, false, true, true, false));
        // Host tab salah kuat bukan grid: label package lain tidak
        // boleh melengkapinya menjadi inventory.
        assertFalse(CloneLogic.cloneGridEvidence(
                true, 23, true, true, true, false, true, true, true));

        // Varian masa depan diterima dari makna kuat, bukan nama.
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence("com.example.cloneapp", own,
                        true, true, true, 3, true, true, true, true,
                        true, true, false, false, false, false, false,
                        false, false, false, false));
        assertEquals(CloneLogic.CLONE_HOST_NONE,
                CloneLogic.cloneHostEvidence("com.example.cloneapp", own,
                        false, false, false, 3, false, false, false,
                        false, false, false, false, false, false, false,
                        false, false, false, false, false));
    }

    @Test
    public void cloneHostSwitchLaunchConsequentialAndGuestGuards() {
        String own = "id.tsuma.assistant2";
        String polestar = CloneLogic.CLONE_PACKAGE_POLESTAR;
        String pengyou = CloneLogic.CLONE_PACKAGE_PENGYOU;
        String guest = "com.geniuscloud.overseasplatform";

        assertTrue(CloneLogic.cloneHostSwitchAllowed(
                false, false, false, false));
        assertFalse(CloneLogic.cloneHostSwitchAllowed(
                true, false, false, false));
        assertFalse(CloneLogic.cloneHostSwitchAllowed(
                false, true, false, false));
        assertFalse(CloneLogic.cloneHostSwitchAllowed(
                false, false, true, false));
        assertFalse(CloneLogic.cloneHostSwitchAllowed(
                false, false, false, true));

        assertFalse(CloneLogic.cloneHostConsequentialAllowed(
                CloneLogic.CLONE_HOST_NONE, false));
        assertFalse(CloneLogic.cloneHostConsequentialAllowed(
                CloneLogic.CLONE_HOST_PROVISIONAL, false));
        assertTrue(CloneLogic.cloneHostConsequentialAllowed(
                CloneLogic.CLONE_HOST_STRONG, false));
        assertTrue(CloneLogic.cloneHostConsequentialAllowed(
                CloneLogic.CLONE_HOST_PROVISIONAL, true));

        assertEquals(polestar, CloneLogic.cloneLaunchPackage(
                polestar, true, true));
        assertEquals(pengyou, CloneLogic.cloneLaunchPackage(
                pengyou, true, true));
        assertEquals(pengyou, CloneLogic.cloneLaunchPackage(
                "", true, false));
        assertEquals(polestar, CloneLogic.cloneLaunchPackage(
                "", false, true));
        assertNull(CloneLogic.cloneLaunchPackage("", true, true));
        assertNull(CloneLogic.cloneLaunchPackage("", false, false));
        assertEquals("com.example.cloneapp",
                CloneLogic.cloneLaunchPackage(
                        "com.example.cloneapp", true, true));

        // Host polestar hanya sesi login dalam konteks clone exact;
        // di luar itu host tidak diadopsi dan tidak menjadi guest.
        assertTrue(CloneLogic.loginSessionAdoptable(
                polestar, guest, polestar, true, own, polestar));
        assertFalse(CloneLogic.loginSessionAdoptable(
                polestar, guest, polestar, false, own, polestar));
        assertTrue(CloneLogic.loginSessionAdoptable(
                guest, guest, polestar, false, own, polestar));
        assertFalse(CloneLogic.loginSessionAdoptable(
                "com.example.foreign", guest, polestar, false,
                own, polestar));
        assertFalse(CloneLogic.loginPackageAdoptable(
                polestar, "", true, own, polestar));
        assertTrue(CloneLogic.loginPackageAdoptable(
                guest, "", true, own, polestar));
        assertFalse(CloneLogic.loginPackageAdoptable(
                guest, "", false, own, polestar));
    }

    @Test
    public void resumeOneToTwentyThreeCreatesExactlyTwentyFour() {
        String own = "id.tsuma.assistant2";
        assertEquals(CloneLogic.CLONE_HOST_STRONG,
                CloneLogic.cloneHostEvidence(
                        CloneLogic.CLONE_PACKAGE_POLESTAR, own,
                        true, true, true, 23, true, true, true, true,
                        true, true, false, false, false, false, false,
                        false, false, false, false));

        TreeSet<Integer> baseline = upToExcept(22);
        TreeSet<Integer> observed = upToExcept(23);
        TreeSet<Integer> pass = upToExcept(23);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, pass, 23));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, true, baseline, pass, 23));
        assertFalse(CloneLogic.cloneCreationAllowedAfterScan(
                true, CloneLogic.CLONE_INTENT_CONFIRM_SENT, false,
                true, baseline, pass, 23));
        assertTrue(CloneLogic.validateManual(pass, 24, 24).ok);
        assertFalse(pass.contains(24));
        assertFalse(pass.contains(25));

        // Sesudah tepat VMOSCloud24 dibuat: baseline 1-23, pass
        // lengkap 1-24 adalah exact sole addition dan selesai.
        TreeSet<Integer> baseline24 = upToExcept(23);
        TreeSet<Integer> pass24 = upToExcept(24);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        baseline24, true, pass24, 24));
        assertFalse(pass24.contains(25));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                true, true, baseline24, pass24, 24));

        // Union yang kehilangan baseline 19-22 sesudah Klon adalah
        // belum lengkap: tidak membuat 24/tidak membuat ulang 23.
        TreeSet<Integer> partial = upToExcept(18);
        assertEquals(CloneLogic.CLONE_VERIFY_INCOMPLETE,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, partial, 23));
        assertFalse(CloneLogic.cloneCreationAllowedAfterScan(
                false, CloneLogic.CLONE_INTENT_CONFIRM_SENT, true,
                true, baseline, partial, 23));
        assertFalse(CloneLogic.cloneRecreateAllowed(
                false, true, baseline, partial, 23));

        // Ekstra adalah mismatch, bukan exact/izin lanjut.
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        baseline, true, upToExcept(24), 23));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        baseline24, true, upToExcept(25), 24));
    }

    @Test
    public void cloneScanDiagnosticIsSafeAndComplete() {
        String own = "id.tsuma.assistant2";
        String polestar = CloneLogic.CLONE_PACKAGE_POLESTAR;
        String diagnostic = CloneLogic.cloneScanDiagnostic(
                polestar, polestar, own,
                CloneLogic.CLONE_HOST_STRONG, 1,
                true, upToExcept(18), true, upToExcept(23),
                set(19, 20, 21, 22, 23), 4, true, true, false, false);
        assertTrue(diagnostic.contains("[scan] root=" + polestar));
        assertTrue(diagnostic.contains("host=" + polestar));
        assertTrue(diagnostic.contains("bukti-host=kuat"));
        assertTrue(diagnostic.contains("fase=1"));
        assertTrue(diagnostic.contains("pass=basic+1–18"));
        assertTrue(diagnostic.contains("teramati=basic+1–23"));
        assertTrue(diagnostic.contains("hilang=19–23"));
        assertTrue(diagnostic.contains("no-new=4"));
        assertTrue(diagnostic.contains("atas=true"));
        assertTrue(diagnostic.contains("bawah=true"));
        assertTrue(diagnostic.contains("jendela-aktif=false"));
        assertTrue(diagnostic.contains("jendela-fokus=false"));
        assertFalse(diagnostic.contains("@"));
        assertFalse(diagnostic.contains("\n"));

        // Package sendiri/sistem/teks bebas disanitasi; tidak ada
        // label bebas, email, atau kata sandi yang dapat bocor.
        String sanitized = CloneLogic.cloneScanDiagnostic(
                own, "bukan package\nrahasia@example.com", own,
                CloneLogic.CLONE_HOST_NONE, 0,
                false, new TreeSet<>(), false, new TreeSet<>(),
                new TreeSet<>(), 0, false, false, true, true);
        assertTrue(sanitized.contains("root=sendiri"));
        assertTrue(sanitized.contains("host=lain"));
        assertFalse(sanitized.contains("rahasia"));
        assertFalse(sanitized.contains("@"));
        assertFalse(sanitized.contains("\n"));
        String system = CloneLogic.cloneScanDiagnostic(
                "com.android.systemui", "android", own,
                CloneLogic.CLONE_HOST_PROVISIONAL, 2,
                true, set(1), true, set(1, 2), set(2), 1,
                true, false, false, true);
        assertTrue(system.contains("root=sistem"));
        assertTrue(system.contains("host=sistem"));
        assertTrue(system.contains("bukti-host=provisional"));
    }

    @Test
    public void job2GateDiesWhenSnapshotRevisionMoves() {
        assertTrue(CloneLogic.job2GateStillValid(1, 7L, 7L, false));
        assertFalse(CloneLogic.job2GateStillValid(1, 7L, 8L, false));
        assertTrue(CloneLogic.job2GateStillValid(2, 7L, 7L, false));
        assertFalse(CloneLogic.job2GateStillValid(2, 7L, 8L, false));
    }
    @Test
    public void cloud257UpwardJourneyPanelOccludedTopRowSpeedAndSlow() {
        // Exact cloud 2.0.57: mulai bawah 11-23, naik hanya sampai
        // 3-23, lalu fase bawah/restart; basic/1/2 tidak terkumpul.
        String bottom = "11@207,12@207,13@207,23@1007";
        String middle = "3@407,4@407,5@407,23@1007";
        String top = "basic@207,1@207,2@207,14@1007";
        assertTrue(CloneLogic.cloneScanWindowMovedUp(bottom, middle));
        assertTrue(CloneLogic.cloneScanWindowMovedUp(middle, top));
        assertFalse(CloneLogic.cloneScanWindowMovedUp(middle, middle));
        assertFalse(CloneLogic.cloneScanWindowMovedUp(middle, bottom));
        assertTrue(CloneLogic.cloneScanWindowMovedDown(top, middle));
        assertTrue(CloneLogic.cloneScanWindowMovedDown(middle, bottom));
        assertFalse(CloneLogic.cloneScanWindowMovedDown(bottom, bottom));
        assertFalse(CloneLogic.cloneScanWindowMovedDown(bottom, middle));
        // Macet di 3: same/no-progress bukan top, parsial bukan izin.
        assertFalse(CloneLogic.cloneScanOriginalTopAnchor(
                true, false, 4, 4, false, false));
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 4, 4, false, false, false, true));
        assertFalse(CloneLogic.cloneScanJourneyCompleteProof(
                false, true, false, upToExcept(23), true, false,
                false, false));
        // Panel ringkas cloud [16,16][704,276], grid mulai y~120:
        // basic/1/2 substansial di grid tetapi visible=false karena
        // tertutup panel sendiri tetap terbaca. Tepi mengintip,
        // offscreen, dan tidak tertutup panel tetap ditolak.
        assertTrue(CloneLogic.cloneLabelReadableInGrid(false,
                40, 180, 180, 230, 0, 120, 720, 1150,
                16, 16, 704, 276));
        assertFalse(CloneLogic.cloneLabelReadableInGrid(false,
                40, 90, 180, 140, 0, 120, 720, 1150,
                16, 16, 704, 276));
        assertFalse(CloneLogic.cloneLabelReadableInGrid(false,
                40, -80, 180, -30, 0, 120, 720, 1150,
                16, 16, 704, 276));
        assertFalse(CloneLogic.cloneLabelReadableInGrid(false,
                40, 407, 180, 457, 0, 120, 720, 1150,
                16, 16, 704, 276));
        // Perjalanan penuh 11-23 -> 3-23 -> basic+1-23 -> bawah.
        TreeSet<Integer> journey = upToExcept(23);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, journey, 23));
        // Umum 40/64, shrink manual, ekstra mismatch, locate 39/40.
        for (int count : new int[]{40, 64}) {
            assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                    true, true, true, upToExcept(count), true,
                    false, false, false));
            // Scan umum sampai 64; pembuatan otomatis tetap cap 40,
            // jadi exact sole addition dinilai pada target <=40 dan
            // ekstra pada 40 tetap mismatch.
            if (count <= 40) {
                assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                        CloneLogic.cloneVerifyDecision(
                                upToExcept(count - 1), true,
                                upToExcept(count), count));
                assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                        CloneLogic.cloneVerifyDecision(
                                upToExcept(count - 1), true,
                                upToExcept(count + 1), count));
            }
        }
        TreeSet<Integer> shrink = upToExcept(39);
        shrink.remove(17);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, shrink, true, false, false, false));
        assertTrue(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 8, 40, 4, false, false));
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 8, 39, 4, false, true));
        // Kecepatan hanya jeda: scan selalu ritme Cepat; keputusan
        // top/bottom/exact sama untuk Cepat/Normal/Lambat dan
        // deadline Cepat tidak dipersingkat dari Normal.
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
            assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                    true, true, true, upToExcept(40), true,
                    false, false, false));
            assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                    CloneLogic.cloneVerifyDecision(
                            upToExcept(39), true, upToExcept(40), 40));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(CloneLogic.stageDeadlineMs(2, 45000),
                CloneLogic.stageDeadlineMs(1, 45000));
        // Clone lambat: sebelum MASUK gate tertutup; sesudah MASUK
        // sekali, halaman auth yang masih tampil bukan sukses/gagal
        // prematur dan gate tidak membuka klik kedua.
        assertFalse(CloneLogic.passwordSubmitGate(
                true, true, true, true, true));
        assertTrue(CloneLogic.passwordSubmitGate(
                true, true, true, true, false));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
        assertEquals(CloneLogic.LOGIN_VERIFY_SUCCESS,
                CloneLogic.loginVerifyDecision(
                        true, false, false, true, false, 2, 20000,
                        false));
    }

    @Test
    public void cloud258WaitingResumeStalePendingFalseAnchorFix() {
        // State waiting-resume exact cloud 2.0.58: satu Periksa
        // ulang, jangkar visible/pass 11-23 lalu bawah no-new dan
        // incomplete basic; retry jangkar 3-23 lalu bawah no-new
        // dan incomplete basic. 23 pure, 24 absent. Fixture ini
        // memainkan urutan keputusan yang sama, bukan unit lepas.
        String bottom = "11@207,12@207,13@207,23@1007";
        String middle = "3@407,4@407,5@407,23@1007";
        String top = "basic@207,1@207,2@207,14@1007";
        int exhausted = 0;
        for (int method : CloneLogic.cloneScanSwipeMethodOrder()) {
            exhausted |= method;
        }
        assertTrue(CloneLogic.cloneScanMethodsExhausted(exhausted));

        // Bacaan pertama sesudah dispatch masih signature lama:
        // belum boleh mask/tepi. Bacaan kedua yang sama baru
        // menetap; bila gerakan terlambat muncul, ia menang.
        assertFalse(CloneLogic.cloneScanPendingSettled(900L, 1));
        assertFalse(CloneLogic.cloneScanPendingSettled(1600L, 1));
        assertTrue(CloneLogic.cloneScanPendingSettled(3400L, 2));
        assertTrue(CloneLogic.cloneScanWindowMovedUp(bottom, middle));
        assertTrue(CloneLogic.cloneScanWindowMovedUp(middle, top));

        // Di 11-23 dan 3-23, movedUp + metode habis bukan atas;
        // metode habis tanpa tepi exact juga bukan bawah.
        for (boolean movedUp : new boolean[]{false, true}) {
            assertFalse(CloneLogic.cloneScanTopAnchorProof(
                    true, false, 2, 2, false, false,
                    true, movedUp, false));
        }
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 1, false, false, true, false));
        assertFalse(CloneLogic.cloneScanNoNewCredited(
                false, true, 2300L, false, false, false));

        // Semantik exact yang tidak mengekspos aksi adalah
        // unavailable: dimask agar tidak diulang, bukan tepi.
        int unavailable = CloneLogic.cloneSemanticScrollOutcome(
                false, true, true, false);
        assertEquals(CloneLogic.SEMANTIC_UNAVAILABLE, unavailable);
        assertEquals(CloneLogic.SCAN_METHOD_SEMANTIC,
                CloneLogic.cloneScanSemanticNoMoveMask(
                        0, unavailable));
        assertEquals(CloneLogic.SEMANTIC_EXACT_REJECTED,
                CloneLogic.cloneSemanticScrollOutcome(
                        false, true, true, true));

        // Perjalanan sah: bawah 11-23 -> tengah 3-23 -> atas
        // basic+1-14 -> turun kontinu 8-23/15-23 -> tepi exact.
        TreeSet<Integer> journey = new TreeSet<>();
        int[][] windows = {
                {11, 23}, {3, 23}, {0, 14}, {8, 23}, {15, 23}};
        TreeSet<Integer> previous = null;
        for (int[] w : windows) {
            TreeSet<Integer> window = new TreeSet<>();
            for (int n = w[0]; n <= w[1]; n++) {
                window.add(n);
                if (n > 0) journey.add(n);
            }
            if (previous != null) {
                assertTrue(CloneLogic.cloneScanWindowContinuous(
                        previous, window));
            }
            previous = window;
        }
        assertEquals(upToExcept(23), journey);
        assertTrue(CloneLogic.cloneScanTopAnchorProof(
                true, true, 1, 0, false, false, false, true,
                false));
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, 4, false, false, true, false));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false,
                false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, journey, 23));
        assertFalse(journey.contains(24));

        // Restart segar membaca shrink manual apa adanya; union
        // lama 1-23 tidak meracuni perjalanan baru 1-5.
        TreeSet<Integer> freshShrink = upToExcept(5);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, freshShrink, true, false,
                false, false));
        assertFalse(freshShrink.contains(23));

        // Label basic yang hanya seperempat tertutup panel tetap
        // terbaca bila substansial di grid; label tak tersentuh
        // panel tetap ditolak.
        assertTrue(CloneLogic.cloneLabelReadableInGrid(false,
                40, 240, 180, 290, 0, 120, 720, 1150,
                16, 16, 704, 253));
        assertFalse(CloneLogic.cloneLabelReadableInGrid(false,
                40, 407, 180, 457, 0, 120, 720, 1150,
                16, 16, 704, 276));

        // Locate/speed/slow tidak berubah: tepi exact locate,
        // scan selalu ritme Cepat, deadline Cepat=Normal.
        assertTrue(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 8, 40, 4, false, false));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
    }

    @Test
    public void cloud259DirectionFalseSemanticEdgeDelayedMovement() {
        // Cloud 2.0.59 exact: lease true, panel [16,16][613,186],
        // grid [0,118][720,1184], visible 11-23 lalu 3-23, semua
        // metode tampak tidak bergerak. Kembali ke basic wajib
        // jari turun y kecil->besar + BACKWARD; pindai/locate
        // turun wajib jari naik y besar->kecil + FORWARD.
        assertEquals(8192, CloneLogic.cloneScanSemanticAction(false));
        assertEquals(4096, CloneLogic.cloneScanSemanticAction(true));
        int[] methods = CloneLogic.cloneScanSwipeMethodOrder();
        assertEquals(CloneLogic.SCAN_METHOD_ORIGINAL_CENTER, methods[0]);
        assertEquals(CloneLogic.SCAN_METHOD_GESTURE_2, methods[1]);
        assertEquals(CloneLogic.SCAN_METHOD_SEMANTIC, methods[3]);
        for (int method : methods) {
            if (method == CloneLogic.SCAN_METHOD_SEMANTIC) continue;
            for (int corridor = 0; corridor < 3; corridor++) {
                int[] toBasic = CloneLogic.cloneScanGestureEndpoints(
                        method, corridor, false,
                        0, 118, 720, 1184, 720, 1280);
                int[] toBottom = CloneLogic.cloneScanGestureEndpoints(
                        method, corridor, true,
                        0, 118, 720, 1184, 720, 1280);
                assertTrue(toBasic[1] < toBasic[2]);
                assertTrue(toBottom[1] > toBottom[2]);
                assertTrue(toBasic[1] > 186);
                assertTrue(toBottom[2] > 186);
                assertEquals(toBasic[0], toBottom[0]);
                assertEquals(toBasic[1], toBottom[2]);
                assertEquals(toBasic[2], toBottom[1]);
            }
        }
        int[] originalToBasic = CloneLogic.cloneScanGestureEndpoints(
                CloneLogic.SCAN_METHOD_ORIGINAL_CENTER, 0, false,
                0, 118, 720, 1184, 720, 1280);
        assertEquals(360, originalToBasic[0]);
        assertEquals(486, originalToBasic[1]);
        assertEquals(922, originalToBasic[2]);
        assertEquals(380, originalToBasic[3]);

        // Penolakan semantik exact + metode habis di 11-23/3-23
        // bukan jangkar atas dan bukan bawah. Gerakan terlambat
        // 11-23 -> 3-23 tetap gerak naik nyata dan mengkreditkan
        // union kontinu; pending basi belum boleh mask.
        String bottom = "11@207,12@207,13@207,23@1007";
        String middle = "3@407,4@407,5@407,23@1007";
        String top = "basic@207,1@207,2@207,14@1007";
        assertFalse(CloneLogic.cloneScanPendingSettled(2300L, 2));
        assertTrue(CloneLogic.cloneScanPendingSettled(3400L, 2));
        assertTrue(CloneLogic.cloneScanWindowMovedUp(bottom, middle));
        assertTrue(CloneLogic.cloneScanWindowMovedUp(middle, top));
        assertFalse(CloneLogic.cloneScanWindowMovedDown(bottom, middle));
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 2, 2, false, false, true, true, true));
        assertFalse(CloneLogic.cloneScanOriginalBottomProof(
                true, 1, false, false, true, true));
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 8, 40, 0, true, false));
        // Bounce dasar: label sama, baris bergeser substansial.
        String bounce = "15@307,16@307,23@1107";
        String settled = "15@207,16@207,23@1007";
        assertTrue(CloneLogic.cloneScanWindowMoved(settled, bounce));
        assertTrue(CloneLogic.cloneScanNoNewCredited(
                false, true, 3400L, true, false, false));
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, 4, false, false, true, false));
        assertTrue(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 8, 40, 4, false, false));

        // Union kontinu basic+1-23, exact sole 23 tanpa 24;
        // umum 40/64, shrink, ekstra, locate 39/40 known-more.
        TreeSet<Integer> journey = upToExcept(23);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, journey, 23));
        assertFalse(journey.contains(24));
        for (int count : new int[]{40, 64}) {
            assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                    true, true, true, upToExcept(count), true,
                    false, false, false));
        }
        TreeSet<Integer> shrink = upToExcept(39);
        shrink.remove(17);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, shrink, true, false, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, upToExcept(41), 40));
        assertFalse(CloneLogic.cloneLocateBottomProof(
                true, true, false, true, 8, 39, 4, false, true));

        // Speed/slow tetap: scan ritme Cepat untuk semua pilihan,
        // deadline Cepat tidak dipersingkat, MASUK sekali.
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertFalse(CloneLogic.passwordSubmitGate(
                true, true, true, true, true));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
    }

    @Test
    public void cloud260TopDownMovementDelayedToForty() {
        // Cloud 2.0.60 exact: lease true, basic [57,190][186,245],
        // pass basic+1-18, observed basic+1-23, fase turun semua
        // metode lama diam, semantik FORWARD tidak tersedia.
        // Koridor ketiga wajib di kanan panel [16,16][613,186]
        // dengan profil input-swipe 350ms; original tetap exact.
        int[] original = CloneLogic.cloneScanGestureEndpoints(
                CloneLogic.SCAN_METHOD_ORIGINAL_CENTER, 0, true,
                0, 118, 720, 1184, 720, 1280);
        assertEquals(360, original[0]);
        assertEquals(922, original[1]);
        assertEquals(486, original[2]);
        assertEquals(380, original[3]);
        int[] side = CloneLogic.cloneScanGestureEndpoints(
                CloneLogic.SCAN_METHOD_GESTURE_2, 2, true,
                0, 118, 720, 1184, 720, 1280);
        assertEquals(662, side[0]);
        assertTrue(side[0] > 613 + 24);
        assertEquals(885, side[1]);
        assertEquals(523, side[2]);
        assertEquals(350, side[3]);
        int[] sideSmall = CloneLogic.cloneScanGestureEndpoints(
                CloneLogic.SCAN_METHOD_SMALL_2, 2, true,
                0, 118, 720, 1184, 720, 1280);
        assertEquals(662, sideSmall[0]);
        assertTrue(sideSmall[1] > sideSmall[2]);

        // Gerakan terlambat/transien yang dibaca pada ritme 700ms:
        // basic+1-18 -> 19-23 -> jendela 40. Union kontinu dan
        // gerak turun nyata; bacaan basi 700ms belum boleh mask.
        String top = "basic@190,1@190,2@190,18@870";
        String delayed = "19@190,20@190,21@190,23@360";
        String forty = "28@190,29@190,30@190,40@700";
        assertFalse(CloneLogic.cloneScanPendingSettled(700L, 1));
        assertTrue(CloneLogic.cloneScanWindowMovedDown(top, delayed));
        assertTrue(CloneLogic.cloneScanWindowMovedDown(delayed, forty));
        TreeSet<Integer> journey = upToExcept(40);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, journey, 40));
        // Bounce/no-new di bawah sesudah gerak nyata tetap bawah;
        // locate 39/40 known-more tidak disimpulkan tidak ada.
        String bounce = "28@290,29@290,30@290,40@800";
        assertTrue(CloneLogic.cloneScanWindowMoved(forty, bounce));
        assertTrue(CloneLogic.cloneScanOriginalBottomProof(
                true, 4, false, false, false, false));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), journey, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), journey, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
    }

    @Test
    public void cloud261BounceRotationReachesRightCorridor() {
        // Cloud 2.0.61 exact: naik basic pass basic+1-18,
        // observed 1-23; turun seq1-8 semua x360 tidak progres,
        // koridor x662 tidak pernah tercapai, waiting 23 pure.
        // Bytecode original: (360,922)->(360,486), 380ms.
        int[] methods = CloneLogic.cloneScanSwipeMethodOrder();
        assertEquals(CloneLogic.SCAN_METHOD_ORIGINAL_CENTER, methods[0]);
        assertEquals(CloneLogic.SCAN_METHOD_GESTURE_2, methods[1]);
        assertEquals(CloneLogic.SCAN_METHOD_GESTURE_0, methods[2]);
        assertEquals(CloneLogic.SCAN_METHOD_SEMANTIC, methods[3]);
        assertEquals(CloneLogic.SCAN_METHOD_MULTI_RIGHT, methods[4]);
        int[] original = CloneLogic.cloneScanGestureEndpoints(
                methods[0], 1, true, 0, 118, 720, 1184, 720, 1280);
        assertEquals(360, original[0]);
        assertEquals(922, original[1]);
        assertEquals(486, original[2]);
        assertEquals(380, original[3]);
        int[] right = CloneLogic.cloneScanGestureEndpoints(
                methods[1], 2, true, 0, 118, 720, 1184, 720, 1280);
        assertEquals(662, right[0]);
        assertEquals(885, right[1]);
        assertEquals(523, right[2]);
        assertEquals(350, right[3]);
        int[] multi = CloneLogic.cloneScanGestureEndpoints(
                CloneLogic.SCAN_METHOD_MULTI_RIGHT, 2, true,
                0, 118, 720, 1184, 720, 1280);
        assertEquals(662, multi[0]);
        assertTrue(multi[1] > right[1]);
        assertTrue(multi[1] > multi[2]);
        assertEquals(360, multi[3]);

        // Bounce basic+1-18: baris bergeser substansial tetapi
        // ekstrem sama. Bukan progres searah, jadi original
        // dimask dan metode berikutnya wajib koridor kanan.
        String top = "basic@190,1@190,2@190,18@870";
        String bounce = "basic@290,1@290,2@290,18@970";
        assertTrue(CloneLogic.cloneScanWindowMoved(top, bounce));
        assertFalse(CloneLogic.cloneScanPendingDirectionalProgress(
                true, top, bounce));
        int mask = CloneLogic.SCAN_METHOD_ORIGINAL_CENTER;
        assertEquals(CloneLogic.SCAN_METHOD_GESTURE_2,
                CloneLogic.cloneScanNextMethod(mask));
        String down = "11@190,12@190,13@190,23@700";
        assertTrue(CloneLogic.cloneScanPendingDirectionalProgress(
                true, top, down));
        assertFalse(CloneLogic.cloneScanPendingDirectionalProgress(
                false, top, down));
        assertTrue(CloneLogic.cloneScanPendingDirectionalProgress(
                false, down, top));

        // Union sederhana basic->turun->bawah exact sole 40;
        // locate 39/40 known-more, speed/slow tidak berubah.
        TreeSet<Integer> journey = upToExcept(40);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, journey, 40));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), journey, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), journey, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
    }

    @Test
    public void cloud263BottomWindowFalseAnchorTerminal() {
        // Cloud 2.0.63 exact: grid bawah sig 11@190..23@1070,
        // node basic terekspos + konteks membuat topProof lama
        // true, fase 0 jangkar palsu, fase 1 mask 8190 berulang.
        assertTrue(CloneLogic.cloneScanTopProof(
                true, true, true, true, false));
        // Basic tidak terkumpul di signature jendela bawah:
        // bukan jangkar, wajib naik kontinu mengumpulkan union.
        assertFalse(CloneLogic.cloneBasicFirstRowProof(
                false, -1, -1, 118, 190));
        // Basic basi di atas grid juga bukan baris pertama.
        assertFalse(CloneLogic.cloneBasicFirstRowProof(
                true, -400, -320, 118, 190));
        // Sebaris pertama dengan nomor teratas: jangkar sejati,
        // termasuk tertutup panel ringkas (bounds tetap nyata).
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 190, 270, 118, 190));
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 190, 270, 118, -1));
        assertFalse(CloneLogic.cloneScanTopAnchorProof(
                true, false, 4, 4, false, false, true, false, true));

        // Terminal metode habis: union parsial 11-23 (baseline
        // 1-23 belum terkumpul) waiting, bukan siklus mask.
        assertEquals(CloneLogic.SCAN_BOTTOM_PARTIAL_WAITING,
                CloneLogic.cloneScanBottomTerminal(
                        true, true, true, false, 13,
                        true, false, false, false));
        // Union lengkap basic+1-40 dari jangkar sejati selesai.
        assertEquals(CloneLogic.SCAN_BOTTOM_FINISH,
                CloneLogic.cloneScanBottomTerminal(
                        true, true, false, true, 40,
                        true, false, false, false));
        assertEquals(CloneLogic.SCAN_BOTTOM_NONE,
                CloneLogic.cloneScanBottomTerminal(
                        true, false, false, true, 40,
                        true, false, false, false));
        // Deadline absolut pasti termasuk restart.
        assertFalse(CloneLogic.cloneScanAbsoluteDeadlineExceeded(
                1000L, 1000L + CloneLogic.CLONE_SCAN_ABSOLUTE_MS));
        assertTrue(CloneLogic.cloneScanAbsoluteDeadlineExceeded(
                1000L, 1001L + CloneLogic.CLONE_SCAN_ABSOLUTE_MS));

        // Exact sole 40, locate 39/40, speed/slow tidak berubah.
        TreeSet<Integer> journey = upToExcept(40);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, journey, 40));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), journey, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), journey, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
    }

    @Test
    public void cloud264CallbackEarlyRestoreTiming() {
        // Cloud 2.0.64: BACKWARD 1-6 visible 11-23 tidak
        // bergerak, jangkar pass 11-23 berulang, lalu
        // basic+1-18 mask 1994 waiting. Bukti 2.0.63:
        // panel-not-touchable -> dispatch -> callback ~1ms,
        // padahal stroke 380-600ms. Callback dini bukan izin
        // memulihkan touchable.
        long dispatchAt = 10_000L;
        assertEquals(729L, CloneLogic.scanGestureRestoreDelayMs(
                dispatchAt, dispatchAt + 1L, 380L));
        assertEquals(949L, CloneLogic.scanGestureRestoreDelayMs(
                dispatchAt, dispatchAt + 1L, 600L));
        assertEquals(0L, CloneLogic.scanGestureRestoreDelayMs(
                dispatchAt, dispatchAt + 730L, 380L));
        assertEquals(930L, CloneLogic.scanGesturePassthroughHoldMs(
                CloneLogic.SCAN_GESTURE_PASSTHROUGH_PRE_MS, 380L));
        assertEquals(1150L, CloneLogic.scanGesturePassthroughHoldMs(
                CloneLogic.SCAN_GESTURE_PASSTHROUGH_PRE_MS, 600L));
        long until = dispatchAt + 730L;
        assertFalse(CloneLogic.scanGesturePassthroughRestoreDue(
                dispatchAt + 1L, until));
        assertFalse(CloneLogic.scanGesturePassthroughRestoreDue(
                until - 1L, until));
        assertTrue(CloneLogic.scanGesturePassthroughRestoreDue(
                until, until));

        // Jangkar basic baris pertama/deadline/terminal 2.0.64
        // dipertahankan; locate 39/40, speed/slow, exact sole.
        assertFalse(CloneLogic.cloneBasicFirstRowProof(
                false, -1, -1, 118, 190));
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 190, 270, 118, 190));
        assertEquals(CloneLogic.SCAN_BOTTOM_PARTIAL_WAITING,
                CloneLogic.cloneScanBottomTerminal(
                        true, true, true, false, 13,
                        true, false, false, false));
        assertTrue(CloneLogic.cloneScanAbsoluteDeadlineExceeded(
                1000L, 1001L + CloneLogic.CLONE_SCAN_ABSOLUTE_MS));
        TreeSet<Integer> journey = upToExcept(40);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, journey, 40));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), journey, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), journey, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
    }

    @Test
    public void cloud265PraDispatchTertundaDispatchSekali() {
        // Cloud 2.0.65: pra-dispatch=200 durasi=380 tahan=930
        // dispatch=tertunda berulang tiap ~943ms, waiting tanpa
        // union/resume/create. Satu seq terkunci: tick duplikat
        // tidak menjadwalkan lease/seq baru, fallback tick
        // sesudah jatuh tempo dispatch tepat sekali.
        long scheduledAt = 15_000L;
        long dueAt = scheduledAt
                + CloneLogic.SCAN_GESTURE_PASSTHROUGH_PRE_MS;
        assertTrue(CloneLogic.scanGestureScheduleAllowed(0L, 7L));
        assertFalse(CloneLogic.scanGestureScheduleAllowed(7L, 8L));
        assertEquals(CloneLogic.SCAN_GESTURE_DISPATCH_WAIT,
                CloneLogic.scanGestureDispatchDecision(
                        7L, 0L, dueAt - 1L, dueAt));
        assertEquals(CloneLogic.SCAN_GESTURE_DISPATCH_DUE,
                CloneLogic.scanGestureDispatchDecision(
                        7L, 0L, dueAt, dueAt));
        // Tick berikutnya pada ritme cloud ~943ms: sudah
        // dispatch, bukan pra-dispatch baru.
        assertEquals(CloneLogic.SCAN_GESTURE_DISPATCH_DONE,
                CloneLogic.scanGestureDispatchDecision(
                        7L, 7L, scheduledAt + 943L, dueAt));
        assertEquals(CloneLogic.SCAN_GESTURE_DISPATCH_DONE,
                CloneLogic.scanGestureDispatchDecision(
                        7L, 7L, scheduledAt + 1886L, dueAt));
        // Cancel dini: satu retry, cancel kedua mask/rotasi,
        // bukan loop metode sama tiap tick.
        assertFalse(CloneLogic.scanGestureCancelShouldMask(1));
        assertTrue(CloneLogic.scanGestureCancelShouldMask(2));
        // Lease tetap pra+durasi+settle; jangkar/deadline/
        // exact sole/locate/speed/slow dipertahankan.
        assertEquals(930L, CloneLogic.scanGesturePassthroughHoldMs(
                200L, 380L));
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 190, 270, 118, 190));
        assertFalse(CloneLogic.cloneBasicFirstRowProof(
                false, -1, -1, 118, 190));
        assertTrue(CloneLogic.cloneScanAbsoluteDeadlineExceeded(
                1000L, 1001L + CloneLogic.CLONE_SCAN_ABSOLUTE_MS));
        TreeSet<Integer> journey = upToExcept(40);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, journey, 40));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), journey, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), journey, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
    }

    @Test
    public void cloud266PanelDetachedGestureLease() {
        // Cloud 2.0.66 exact: dispatch sekali/callback selesai,
        // fase0 metode1-6 BACKWARD visible11-23 semua
        // tidak-bergerak, jangkar pass11-23, waiting tanpa
        // union/resume/create. NOT_TOUCHABLE belum cukup:
        // lease hanya sah bila panel benar-benar lepas dari
        // WindowManager, dan refresh tidak boleh memasangnya
        // kembali sebelum pra+durasi+settle selesai.
        assertTrue(CloneLogic.scanGesturePanelDetachedActive(
                true, true, true, false));
        assertFalse(CloneLogic.scanGesturePanelDetachedActive(
                true, true, false, true));
        assertFalse(CloneLogic.scanGesturePanelDetachedActive(
                true, true, true, true));
        assertFalse(CloneLogic.scanGesturePanelDetachedActive(
                false, true, true, false));
        long until = 20_000L
                + CloneLogic.scanGesturePassthroughHoldMs(200L, 380L);
        assertFalse(CloneLogic.scanGesturePanelReattachAllowed(
                true, true, until - 1L, until));
        assertTrue(CloneLogic.scanGesturePanelReattachAllowed(
                true, true, until, until));
        int restoredFlags = CloneLogic.scanGestureOverlayFlags(
                CloneLogic.OVERLAY_FLAG_NOT_FOCUSABLE
                        | CloneLogic.OVERLAY_FLAG_NOT_TOUCHABLE
                        | CloneLogic.OVERLAY_FLAG_LAYOUT_IN_SCREEN,
                false);
        assertFalse(CloneLogic.scanGesturePanelControlsRestored(
                false, true, false, restoredFlags));
        assertTrue(CloneLogic.scanGesturePanelControlsRestored(
                false, false, true, restoredFlags));
        // Dispatch sekali, jangkar/deadline/terminal, exact
        // sole, locate39/40, speed/slow tidak berubah.
        assertTrue(CloneLogic.scanGestureScheduleAllowed(0L, 9L));
        assertFalse(CloneLogic.scanGestureScheduleAllowed(9L, 10L));
        assertEquals(CloneLogic.SCAN_GESTURE_DISPATCH_DONE,
                CloneLogic.scanGestureDispatchDecision(
                        9L, 9L, until + 943L, 20_200L));
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 190, 270, 118, 190));
        assertFalse(CloneLogic.cloneBasicFirstRowProof(
                false, -1, -1, 118, 190));
        assertTrue(CloneLogic.cloneScanAbsoluteDeadlineExceeded(
                1000L, 1001L + CloneLogic.CLONE_SCAN_ABSOLUTE_MS));
        TreeSet<Integer> journey = upToExcept(40);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, journey, 40));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), journey, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), journey, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
    }

    @Test
    public void cloud267CompleteScanResume() {
        // Cloud 2.0.67 exact: panel lepas bekerja, atas pass
        // basic+1-23 teramati basic+1-23 terlihat basic+1-18
        // hilang tidak-ada; bawah metode habis union lengkap
        // pass basic+1-23 terlihat11-23 atas=true bawah=true.
        // Tetapi UI waiting, tidak ada resume/create24.
        TreeSet<Integer> journey = upToExcept(23);
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, journey, true, false, false, false));
        assertEquals(CloneLogic.SCAN_BOTTOM_FINISH,
                CloneLogic.cloneScanBottomTerminal(
                        true, true, false, true, journey.size(),
                        true, false, false, false));
        // Akar transisi: rentang manual 23-24 dibuka ulang saat
        // 23 sudah ada; validasi awal menolak start<=tertinggi,
        // padahal kelanjutan exact adalah 24 di dalam Sampai.
        assertFalse(CloneLogic.validateManual(journey, 23, 24).ok);
        assertEquals(24, CloneLogic.job1Continuation(journey, 23, 24));
        assertTrue(CloneLogic.job1RangeResumeAllowed(journey, 23, 24));
        assertTrue(CloneLogic.cloneScanCompleteResumeAllowed(
                true, true, false));
        assertFalse(CloneLogic.cloneScanCompleteResumeAllowed(
                false, true, false));
        assertFalse(CloneLogic.cloneScanCompleteResumeAllowed(
                true, true, true));
        // 23 tidak dibuat ulang: exact sole dari baseline
        // 1-22 ke union 1-23, lalu baseline resume 1-23 dan
        // target berikutnya hanya 24.
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(22), true, journey, 23));
        assertTrue(CloneLogic.cloneCreationAllowedAfterScan(
                true, CloneLogic.CLONE_INTENT_NONE, false,
                true, journey, journey, 24));
        // Parsial/bolong/lompat tetap waiting, bukan resume.
        assertEquals(CloneLogic.SCAN_BOTTOM_PARTIAL_WAITING,
                CloneLogic.cloneScanBottomTerminal(
                        true, true, true, false, 13,
                        true, false, false, false));
        assertFalse(CloneLogic.job1RangeResumeAllowed(
                upToExcept(24, 23), 23, 24));
        assertFalse(CloneLogic.job1RangeResumeAllowed(
                journey, 25, 26));
        assertFalse(CloneLogic.job1RangeResumeAllowed(
                upToExcept(24), 23, 24));
        // Panel lepas/jangkar/deadline/locate39-40/speed/slow
        // dipertahankan.
        assertTrue(CloneLogic.scanGesturePanelDetachedActive(
                true, true, true, false));
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 190, 270, 118, 190));
        assertTrue(CloneLogic.cloneScanAbsoluteDeadlineExceeded(
                1000L, 1001L + CloneLogic.CLONE_SCAN_ABSOLUTE_MS));
        TreeSet<Integer> journey40 = upToExcept(40);
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        upToExcept(39), true, journey40, 40));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(38), journey40, 39));
        assertTrue(CloneLogic.cloneLocateKnownMoreMustExist(
                upToExcept(39), journey40, 40));
        for (int speed = 0; speed <= 2; speed++) {
            assertEquals(0, CloneLogic.timingSpeed(speed, true));
        }
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(CloneLogic.LOGIN_VERIFY_WAIT,
                CloneLogic.loginVerifyDecision(
                        true, true, false, true, false, 0, 20000,
                        false));
    }

    @Test
    public void auditFinal270PanelBottomForeignAppFixes() {
        // Panel: tinggi aktual menang atas estimasi, dibatasi layar.
        assertEquals(592, CloneLogic.panelEffectiveHeightDp(470, 592, 640));
        assertEquals(520, CloneLogic.panelEffectiveHeightDp(520, 96, 640));
        assertEquals(640, CloneLogic.panelEffectiveHeightDp(592, 900, 640));

        // Bukti jendela bawah: jangkar atas macet (basic+1-18,
        // label terakhir memotong tepi grid 1184) bukan bawah,
        // walau bounce/metode habis. Jendela bawah cloud 11-23
        // (23 berakhir 1125, celah 59px) sesudah turun nyata
        // adalah bawah. Grid pendek muat satu jendela juga bawah.
        assertFalse(CloneLogic.cloneScanBottomWindowProof(
                false, true, 1241, 1184, 32, false, true));
        assertFalse(CloneLogic.cloneScanBottomWindowProof(
                true, false, 1241, 1184, 32, false, true));
        assertTrue(CloneLogic.cloneScanBottomWindowProof(
                true, false, 1125, 1184, 32, false, true));
        assertTrue(CloneLogic.cloneScanBottomWindowProof(
                false, true, 760, 1184, 32, false, true));
        assertTrue(CloneLogic.cloneScanBottomWindowProof(
                false, false, 1241, 1184, 32, true, true));
        assertFalse(CloneLogic.cloneScanBottomWindowProof(
                false, true, 760, 1184, 32, false, false));
        assertTrue(CloneLogic.cloneScanBottomWindowProof(
                true, false, 0, 0, 32, false, false));
        // Terminal metode habis tanpa bukti jendela bawah parsial.
        assertEquals(CloneLogic.SCAN_BOTTOM_PARTIAL_WAITING,
                CloneLogic.cloneScanBottomTerminal(
                        true, true, true, true, 18, true,
                        false, false, false));
        assertEquals(CloneLogic.SCAN_BOTTOM_FINISH,
                CloneLogic.cloneScanBottomTerminal(
                        true, true, false, true, 40, true,
                        false, false, false));

        // Halaman berikutnya aplikasi asing/launcher bukan sukses;
        // Magic Box root host/guest terikat tetap sukses.
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, false));
        assertTrue(CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, true));
    }

    @Test
    public void cloud271AlreadyLoggedInCepat() {
        // Cloud 2.0.71: single40 sudah Selesai, email pasangan exact,
        // bound, Cepat, langsung beranda VMOS; status lama tertimpa
        // dan kolom auth basi tak tampil menolak home, lalu recovery
        // membuka ulang sambil mereset budget ~9 menit.
        assertFalse(CloneLogic.authFieldBlocksHome(false, true, true));
        assertFalse(CloneLogic.authFieldBlocksHome(true, true, false));
        assertTrue(CloneLogic.authFieldBlocksHome(true, true, true));
        assertEquals(-1, CloneLogic.emailFieldScore(
                true, true, true, false, false, true, true));
        assertTrue(CloneLogic.vmosHomeEvidence(true, 0,
                CloneLogic.authFieldBlocksHome(false, true, true),
                false));
        assertEquals(CloneLogic.HOME_COMPLETION_DONE,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, false, false, false, true, true));
        // Tanpa selesai lama atau pasangan exact tetap tanya; captcha,
        // auth nyata, grid, dan sesi tak exact tetap bukan sukses.
        assertEquals(CloneLogic.HOME_COMPLETION_ASK,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, false, false, false, false, true));
        assertEquals(CloneLogic.HOME_COMPLETION_ASK,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, false, false, false, true, false));
        assertEquals(CloneLogic.HOME_COMPLETION_NONE,
                CloneLogic.homeCompletionDecision(
                        true, true, true, false, false,
                        false, false, false, false, true, true));
        assertEquals(CloneLogic.HOME_COMPLETION_NONE,
                CloneLogic.homeCompletionDecision(
                        false, true, false, false, false,
                        false, false, false, false, true, true));
        // Recovery nomor sama mempertahankan budget; begin baru nol.
        assertEquals(1, CloneLogic.recoveryBudgetAfterBegin(1, true));
        assertEquals(5, CloneLogic.recoveryBudgetAfterBegin(5, true));
        assertEquals(0, CloneLogic.recoveryBudgetAfterBegin(5, false));
        // Cepat tidak memendekkan deadline halaman lambat.
        assertEquals(CloneLogic.stageDeadlineMs(1, 45000),
                CloneLogic.stageDeadlineMs(0, 45000));
        assertEquals(72000L, CloneLogic.stageDeadlineMs(0, 45000));
    }

    @Test
    public void cloud272AlreadyLoggedInUnknownPage() {
        // Cloud 2.0.72: satu40 sudah-login, pasangan exact, Cepat;
        // sel exact diketuk, status "Aku buka VMOSCloud40" menetap,
        // lalu Pemulihan ke-4 halaman tidak kukenali. Halaman sesudah
        // login dapat UNKNOWN ber-root host (Magic Box/WebView) dan
        // tidak punya sapaan/dua penanda home.
        assertTrue(CloneLogic.vmosPostLoginMarkerText(
                "VMOS Magic Box"));
        assertFalse(CloneLogic.vmosPostLoginMarkerText("Masuk ke akun"));
        // UNKNOWN generik: tunggu menetap lama, bukan recovery dan
        // bukan sukses splash sesaat.
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_WAIT,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, false, false,
                        3, 12000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_DONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, false, false,
                        3, 20000L));
        // Magic Box adalah makna sesudah login terbukti: menetap
        // singkat cukup, tetap dengan semua gerbang exact.
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_WAIT,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        2, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_DONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L));
        // Auth basi tak tampil tidak menolak; auth tampil menolak.
        assertFalse(CloneLogic.authFieldBlocksHome(false, true, true));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, true,
                        true, false, false, false, false, false,
                        3, 20000L));
        // Tanpa transisi exact/status lama/pasangan exact/root
        // terikat/konten terlihat bukan sukses ditebak.
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, false, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, false, true, true, true,
                        false, false, false, false, false, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, false, true, true,
                        false, false, false, false, false, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, false, true,
                        false, false, false, false, false, false,
                        3, 20000L));
        // Grid/halaman host, captcha, error, dialog asing, dan email
        // lain masing-masing menolak selesai.
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, false,
                        false, true, false, false, false, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, false,
                        false, false, true, false, false, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, false,
                        false, false, false, true, false, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, true, false,
                        3, 20000L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInUnknownPageDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, false, true,
                        3, 20000L));
    }

    @Test
    public void cloud273PromoActivityDialog() {
        // Cloud 2.0.73 VMOSCloud40 sudah-login: fokus guest
        // geniuscloud MainActivity, topResumed host pengyou
        // ActivityStub$P2, root pengyou 11 node tanpa teks.
        // operate_container/activity_img/viewPager/RecyclerView
        // [66,175][654,995], close_activity [333,1023][387,1077]
        // pada 720×1280: dialog promo image-only di atas halaman
        // sesudah login.
        int[] promo = {66, 175, 654, 995};
        int[] close = {333, 1023, 387, 1077};
        assertTrue(CloneLogic.promoActivityStructureEvidence(
                720, 1280, promo, promo, promo, close));
        // Geometri bukan promo: pager kecil, close besar/di dalam
        // pager/tidak terpusat, atau wadah hilang tidak diakui.
        assertFalse(CloneLogic.promoActivityStructureEvidence(
                720, 1280, promo, promo,
                new int[]{66, 175, 300, 500}, close));
        assertFalse(CloneLogic.promoActivityStructureEvidence(
                720, 1280, promo, promo, promo,
                new int[]{66, 1023, 654, 1077}));
        assertFalse(CloneLogic.promoActivityStructureEvidence(
                720, 1280, promo, promo, promo,
                new int[]{333, 900, 387, 954}));
        assertFalse(CloneLogic.promoActivityStructureEvidence(
                720, 1280, promo, promo, promo,
                new int[]{600, 1023, 654, 1077}));
        assertFalse(CloneLogic.promoActivityStructureEvidence(
                720, 1280, null, promo, promo, close));

        // Menetap singkat lalu dismiss sekali; sesudah dismiss
        // verifikasi halaman bawahnya, tidak dismiss ulang.
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 1, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_DISMISS,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        true, 3, 5000L, 5000L));
        // Promo masih tampil sesudah batas verifikasi: bukan
        // dismiss ulang dan bukan selesai dari promo semata.
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        true, 3, 20000L, 10000L));

        // Tanpa transisi exact/status Selesai lama/pasangan exact/
        // root terikat/fokus/struktur/teks kosong bukan dismiss.
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        false, true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, false, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, false, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, false, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, false, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, false,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L));

        // Auth/grid-host/captcha/error/dialog asing/email lain
        // masing-masing menolak dismiss (waiting di service).
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        true, false, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, true, false, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, true, false, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, true, false, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, false, true, false,
                        false, 2, 600L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, false, false, true,
                        false, 2, 600L, 0L));
    }

    @Test
    public void cloud274PromoAfterStatusOverwritten() {
        // Cloud 2.0.74: P2 satu40 sudah-login Cepat exact, promo
        // tidak ditutup, Pemulihan ke-5, job2Status40 Gagal. Status
        // Selesai lama sudah tertimpa Menunggu/Gagal oleh recheck
        // gagal sebelumnya, jadi previouslyCompleted=false.
        // Tanpa bukti historis dan tanpa fokus guest: tetap tolak.
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, false));
        // Fallback aman: transisi sel exact + email exact + promo
        // exact + fokus guest MainActivity tanpa auth. Menetap
        // lebih lama dulu, lalu dismiss sekali (bukan sukses).
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1799L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_DISMISS,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        // Sesudah dismiss: verifikasi halaman bawah, tidak dismiss
        // ulang; promo persisten bukan selesai dari promo semata.
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        true, 3, 5000L, 5000L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        true, 3, 20000L, 10000L, true));
        // Fallback tidak melonggarkan gerbang lain: tanpa transisi
        // exact/email exact/root/fokus/struktur/teks kosong, atau
        // auth/grid/captcha/error/dialog asing/email lain tampil,
        // masing-masing menolak dismiss.
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        false, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, false, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, false, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, false, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, false, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, false,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        true, false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, true, false, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, true, false, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, true, false, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, true, false,
                        false, 3, 1800L, 0L, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, true,
                        false, 3, 1800L, 0L, true));
        // Jalur historis tetap seperti sebelumnya: menetap singkat.
        assertEquals(CloneLogic.PROMO_ACTIVITY_DISMISS,
                CloneLogic.promoActivityDecision(
                        true, true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L, false));
    }

    @Test
    public void cloud275PromoMultiWindowSnapshot() {
        // Cloud 2.0.75 masih recovery. Snapshot gabungan nyata:
        // window0 guest genius fokus MainActivity root kosong,
        // window1 host pengyou promo 11 node, window2 grid host
        // basi tidak aktif, window3 auth basi tidak aktif. Active
        // host dapat menimpa activePackage, tetapi fokus guest
        // terpisah tetap bukti.
        int guestWindow = 0;
        int promoWindow = 1;
        int staleGridWindow = 2;
        int staleAuthWindow = 3;
        assertFalse(CloneLogic.promoBlockerInScope(
                staleGridWindow, promoWindow, false, false));
        assertFalse(CloneLogic.promoBlockerInScope(
                staleAuthWindow, promoWindow, false, false));
        assertTrue(CloneLogic.promoBlockerInScope(
                promoWindow, promoWindow, false, false));
        assertTrue(CloneLogic.promoBlockerInScope(
                guestWindow, promoWindow, false, true));
        assertTrue(CloneLogic.promoBlockerInScope(
                guestWindow, promoWindow, true, false));
        assertTrue(CloneLogic.promoGuestMainFocusEvidence(
                true, true, false, false, false));
        assertTrue(CloneLogic.promoGuestMainFocusEvidence(
                false, true, false, false, false));
        assertFalse(CloneLogic.promoGuestMainFocusEvidence(
                false, false, false, false, false));
        // Grid basi mengklasifikasi CLONE_MAIN: tick promo tetap
        // wajib dipanggil sebelum submit; sesudah submit tidak.
        assertTrue(CloneLogic.promoPageGateAllowsTick(
                false, true, true, false));
        assertFalse(CloneLogic.promoPageGateAllowsTick(
                false, true, false, false));
        assertFalse(CloneLogic.promoPageGateAllowsTick(
                false, true, true, true));
        assertTrue(CloneLogic.promoPageGateAllowsTick(
                true, false, false, false));
        // Jendela promo exact didahulukan saat merge cap node.
        assertEquals(1, CloneLogic.promoWindowMergePriority(true, true));
        assertEquals(0, CloneLogic.promoWindowMergePriority(true, false));
        assertEquals(0, CloneLogic.promoWindowMergePriority(false, true));

        int[] promo = {66, 175, 654, 995};
        int[] close = {333, 1023, 387, 1077};
        assertTrue(CloneLogic.promoActivityStructureEvidence(
                720, 1280, promo, promo, promo, close));
        // Blocker stale grid/auth di luar scope menjadi false:
        // fallback fokus guest dismiss sekali sesudah menetap.
        assertEquals(CloneLogic.PROMO_ACTIVITY_DISMISS,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        CloneLogic.promoBlockerInScope(
                                staleAuthWindow, promoWindow,
                                false, false),
                        CloneLogic.promoBlockerInScope(
                                staleGridWindow, promoWindow,
                                false, false),
                        false, false, false, false,
                        false, 3, 1800L, 0L,
                        CloneLogic.promoGuestMainFocusEvidence(
                                true, true, false, false, false)));
        // Auth foreground guest fokus tetap blocker nyata.
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        CloneLogic.promoBlockerInScope(
                                guestWindow, promoWindow,
                                false, true),
                        false, false, false, false, false,
                        false, 3, 1800L, 0L, true));
    }

    @Test
    public void cloud276CloseOnlyPromoSnapshot() {
        // Log exact 2.0.76: UNKNOWN root/active/focused host,
        // titleMain0, candidate windows1/3, nodes5,
        // idsRaw0:0:0:1 visible/enabled close only,
        // sameWindow0 structure0 exact1 hist0. Bukan cap node:
        // struktur operate/image/pager memang absen snapshot.
        int[] close = {333, 1023, 387, 1077};
        assertTrue(CloneLogic.promoCloseOnlyStructureEvidence(
                720, 1280, close, 0, 0, 0, 1, 1, 1));
        // Id struktur sebagian, close ganda/tak visible/tak
        // enabled, atau geometri bukan close promo bawah-tengah
        // bukan bukti close-only.
        assertFalse(CloneLogic.promoCloseOnlyStructureEvidence(
                720, 1280, close, 1, 0, 0, 1, 1, 1));
        assertFalse(CloneLogic.promoCloseOnlyStructureEvidence(
                720, 1280, close, 0, 0, 0, 2, 1, 1));
        assertFalse(CloneLogic.promoCloseOnlyStructureEvidence(
                720, 1280, close, 0, 0, 0, 1, 0, 1));
        assertFalse(CloneLogic.promoCloseOnlyStructureEvidence(
                720, 1280, close, 0, 0, 0, 1, 1, 0));
        assertFalse(CloneLogic.promoCloseOnlyStructureEvidence(
                720, 1280, new int[]{600, 1023, 654, 1077},
                0, 0, 0, 1, 1, 1));
        assertFalse(CloneLogic.promoCloseOnlyStructureEvidence(
                720, 1280, new int[]{333, 300, 387, 354},
                0, 0, 0, 1, 1, 1));

        // Exact1 hist0 titleMain0: menetap 3 tick/1,8 detik lalu
        // dismiss sekali. Dismiss bukan sukses; bawah diverifikasi.
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1799L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_DISMISS,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        true, 3, 5000L, 5000L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        true, 3, 20000L, 10000L));

        // Tanpa transisi exact/email exact/root host/fokus/
        // close-only/teks kosong, atau blocker apa pun: tolak.
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, false, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, false, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, false, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, false, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        true, false, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, true, false, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, true, false, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, true, false, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, true, false,
                        false, 3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoCloseOnlyDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, true,
                        false, 3, 1800L, 0L));
    }

    @Test
    public void auditFinal278Pekerjaan2PanelFixes() {
        // P2-1 dismiss promo bukan bukti historis: UNKNOWN menetap
        // tanpa riwayat asli tidak menjadi DONE.
        assertFalse(CloneLogic.historicalCompletedEvidence(false, false));
        assertTrue(CloneLogic.historicalCompletedEvidence(true, false));
        assertTrue(CloneLogic.historicalCompletedEvidence(false, true));
        assertTrue(CloneLogic.alreadyLoggedInUnknownPageDecision(
                true, false, true, true, true, false,
                false, false, false, false, false, false, 10, 10000L)
                != CloneLogic.ALREADY_LOGGED_IN_DONE);

        // P2-2 konteks exact hanya ketukan sel exact, bukan tahap.
        assertFalse(CloneLogic.job2ExactLoginContextEvidence(false, false));
        assertTrue(CloneLogic.job2ExactLoginContextEvidence(true, false));
        assertTrue(CloneLogic.job2ExactLoginContextEvidence(false, true));

        // P2-3 latch masked persisten sesudah MASUK: kolom kosong
        // pada restore verifikasi/waiting, bukan isi + MASUK kedua.
        assertEquals(CloneLogic.PASS_ROUTE_VERIFY,
                CloneLogic.passwordResumeRoute(true, true, true, true,
                        false, true));
        assertEquals(CloneLogic.PASS_ROUTE_FILL,
                CloneLogic.passwordResumeRoute(true, true, true, true,
                        false, false));
        assertTrue(CloneLogic.passwordWaitingChoiceRoute(
                "verify-skip", "lanjut", true, true, true, true, true,
                false, false, true, true)
                != CloneLogic.WAIT_PASS_CHOICE_FILL);
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_FILL,
                CloneLogic.passwordWaitingChoiceRoute(
                        "verify-skip", "lanjut", true, true, true, true,
                        true, false, false, true, false));

        // P2-4 prompt kode = waiting khusus; kode salah tetap error.
        assertTrue(CloneLogic.verificationCodePromptText(
                "Masukkan kode verifikasi"));
        assertTrue(CloneLogic.verificationCodePromptText(
                "Kode verifikasi telah dikirim ke emailmu"));
        assertFalse(CloneLogic.loginErrorText(
                "Masukkan kode verifikasi"));
        assertTrue(CloneLogic.loginErrorText("Kode verifikasi salah"));
        assertFalse(CloneLogic.verificationCodePromptText(
                "Kode verifikasi salah"));
        assertFalse(CloneLogic.verificationCodePromptText(
                "Masuk dengan Kode Verifikasi"));
        assertFalse(CloneLogic.verificationCodePromptText("Dapatkan kode"));
        assertEquals("Sudah kuselesaikan, periksa ya",
                CloneLogic.waitingPrimaryChoiceLabel("code"));
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_SKIP,
                CloneLogic.passwordWaitingChoiceRoute(
                        "code", "lewati", false, false, false, false,
                        false, false, false, false, false));

        // P2-5 snapshot gabungan: foreground lalu tahap menang.
        assertEquals(CloneLogic.LOGIN_PAGE_PASSWORD,
                CloneLogic.loginPageChoice(true, true, false, true,
                        false, false));
        assertEquals(CloneLogic.LOGIN_PAGE_EMAIL,
                CloneLogic.loginPageChoice(true, true, true, false,
                        false, true));
        assertEquals(CloneLogic.LOGIN_PAGE_PASSWORD,
                CloneLogic.loginPageChoice(true, true, true, true,
                        false, true));
        assertEquals(CloneLogic.LOGIN_PAGE_EMAIL,
                CloneLogic.loginPageChoice(true, true, false, false,
                        true, false));
        assertEquals(CloneLogic.LOGIN_PAGE_EMAIL,
                CloneLogic.loginPageChoice(true, false, false, false,
                        false, true));
        assertEquals(CloneLogic.LOGIN_PAGE_NONE,
                CloneLogic.loginPageChoice(false, false, true, true,
                        true, true));

        // P2-6 Semua dibatasi 40 di seleksi; inventory >40 terbaca.
        TreeSet<Integer> det = new TreeSet<>();
        for (int n = 38; n <= 42; n++) det.add(n);
        assertEquals(java.util.Arrays.asList(38, 39, 40),
                CloneLogic.selectJob2Numbers(1, 3, det, 1, 1, 1, null));
        TreeSet<Integer> union = CloneLogic.unionObserved(
                new TreeSet<>(java.util.Arrays.asList(39, 40)),
                new TreeSet<>(java.util.Arrays.asList(41, 42)));
        assertEquals(new TreeSet<>(java.util.Arrays.asList(39, 40, 41, 42)),
                union);

        // P2-7 tap dismiss promo ditolak dibatasi lalu waiting.
        assertEquals(CloneLogic.PROMO_DISMISS_RETRY,
                CloneLogic.promoDismissRejectDecision(1));
        assertEquals(CloneLogic.PROMO_DISMISS_RETRY,
                CloneLogic.promoDismissRejectDecision(2));
        assertEquals(CloneLogic.PROMO_DISMISS_WAITING,
                CloneLogic.promoDismissRejectDecision(3));

        // P2-8 status Dilewati terpusat; restore tidak mengantre lagi.
        assertEquals("Dilewati", CloneLogic.job2SkippedStatus());
        assertFalse(CloneLogic.job2RestoreQueueInclude(
                "Dilewati", true, true));
        assertFalse(CloneLogic.job2RestoreQueueInclude(
                "Selesai", true, true));
        assertTrue(CloneLogic.job2RestoreQueueInclude(
                "Dikerjakan", false, false));
        assertFalse(CloneLogic.job2RestoreQueueInclude(
                "Gagal", false, false));
        assertTrue(CloneLogic.job2RestoreQueueInclude(
                "Gagal", true, false));

        // P2-9 wipe hanya sukses dengan semua bukti bersih.
        assertTrue(CloneLogic.wipeCleanProof(true, false, true));
        assertFalse(CloneLogic.wipeCleanProof(false, false, true));
        assertFalse(CloneLogic.wipeCleanProof(true, true, true));
        assertFalse(CloneLogic.wipeCleanProof(true, false, false));

        // P1-1 semantic no-candidate: tunggu terbatas lalu mask+lanjut.
        assertEquals(CloneLogic.SEMANTIC_NO_CANDIDATE_WAIT,
                CloneLogic.cloneScanSemanticNoCandidateDecision(0));
        assertEquals(CloneLogic.SEMANTIC_NO_CANDIDATE_WAIT,
                CloneLogic.cloneScanSemanticNoCandidateDecision(2));
        assertEquals(CloneLogic.SEMANTIC_NO_CANDIDATE_MASK_CONTINUE,
                CloneLogic.cloneScanSemanticNoCandidateDecision(3));

        // P1-2 overlap basic tidak mengalahkan lompatan nomor.
        TreeSet<Integer> before = new TreeSet<>();
        before.add(0);
        for (int n = 1; n <= 8; n++) before.add(n);
        TreeSet<Integer> jumped = new TreeSet<>();
        jumped.add(0);
        for (int n = 10; n <= 16; n++) jumped.add(n);
        assertFalse(CloneLogic.cloneScanWindowContinuous(before, jumped));
        TreeSet<Integer> overlap = new TreeSet<>();
        overlap.add(0);
        for (int n = 5; n <= 12; n++) overlap.add(n);
        assertTrue(CloneLogic.cloneScanWindowContinuous(before, overlap));
        TreeSet<Integer> basicOnly = new TreeSet<>();
        basicOnly.add(0);
        assertTrue(CloneLogic.cloneScanWindowContinuous(basicOnly, before));
        assertTrue(CloneLogic.cloneScanWindowContinuous(before, basicOnly));
        assertFalse(CloneLogic.cloneScanWindowContinuous(
                basicOnly, jumped));
        assertFalse(CloneLogic.cloneScanWindowContinuous(
                jumped, basicOnly));
        TreeSet<Integer> noBasic = new TreeSet<>();
        for (int n = 1; n <= 8; n++) noBasic.add(n);
        assertTrue(CloneLogic.cloneScanWindowContinuous(basicOnly, noBasic));

        // P1-3 pending range lengkap diadopsi lalu selesai.
        assertTrue(CloneLogic.job1PendingRangeAdoptable(0));
        assertTrue(CloneLogic.job1PendingRangeAdoptable(24));
        assertFalse(CloneLogic.job1PendingRangeAdoptable(-1));

        // P1-4 gesture Klon tertunda ditolak kembali CONFIRM.
        assertTrue(CloneLogic.delayedKlonRejectedNeedsConfirm(
                true, true, false));
        assertFalse(CloneLogic.delayedKlonRejectedNeedsConfirm(
                true, true, true));
        assertFalse(CloneLogic.delayedKlonRejectedNeedsConfirm(
                true, false, false));
        assertFalse(CloneLogic.delayedKlonRejectedNeedsConfirm(
                false, true, false));

        // P1-6 Pause footer enabled selama berjalan termasuk waiting.
        assertTrue(CloneLogic.enginePauseFooterEnabled(true));
        assertFalse(CloneLogic.enginePauseFooterEnabled(false));
    }

    @Test
    public void cloud278BasicOnlyStale40() {
        // Cloud 2.0.78: Clone App 4.2.0 hanya basic
        // [205,306][335,370], target manual 1-40 benar, tetapi
        // prefs basi cloneNumbers=1-40/highest=40/revision=233.
        // Grid basic-only top+bottom/no-number yang stabil adalah
        // inventory lengkap kosong otoritatif; snapshot basi tidak
        // boleh mengklasifikasikannya incomplete atau menahan sync.
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 306, 370, 118, -1));
        assertTrue(CloneLogic.cloneScanBottomWindowProof(
                false, true, 370, 1184, 32, false, true));
        assertTrue(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 0, true,
                false, false, false, 3, 1000L));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, set(), true,
                false, false, false));

        // Inventory kosong hasil scan live menggantikan stale 1-40:
        // highest 0, berikutnya 1, manual 1-40 sah, dan sesudah
        // Klon hanya {1} yang exact sole addition dari baseline {}.
        TreeSet<Integer> stale = upToExcept(40);
        TreeSet<Integer> liveEmpty = set();
        assertEquals(40, CloneLogic.highest(stale));
        assertEquals(0, CloneLogic.highest(liveEmpty));
        assertEquals(1, CloneLogic.nextNumber(liveEmpty));
        assertTrue(CloneLogic.validateManual(
                liveEmpty, 1, CloneLogic.AUTO_MAX).ok);
        assertEquals(1, CloneLogic.job1Continuation(
                liveEmpty, 1, CloneLogic.AUTO_MAX));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        liveEmpty, true, set(1), 1));
        assertEquals(CloneLogic.CLONE_VERIFY_MISMATCH,
                CloneLogic.cloneVerifyDecision(
                        liveEmpty, true, set(1, 2), 1));

        // Anti-subset grid panjang/scrolled tidak dilemahkan:
        // nomor terlihat/terkumpul, basic bukan baris pertama,
        // bawah belum terbukti, host/konteks lemah, duplikat,
        // truncasi, lompatan, atau bacaan belum stabil tetap
        // bukan inventory kosong lengkap.
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 1, 0, true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 40, true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, false, 0, 0, true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 0, false,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                false, true, true, 0, 0, true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, false, true, 0, 0, true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 0, true,
                true, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 0, true,
                false, true, false, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 0, true,
                false, false, true, 3, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 0, true,
                false, false, false, 1, 1000L));
        assertFalse(CloneLogic.cloneBasicOnlyCompleteProof(
                true, true, true, 0, 0, true,
                false, false, false, 3, 899L));
    }

    @Test
    public void cloud279BasicPlusOneVerify() {
        // Cloud 2.0.79: basic-only sync kosong rev234, Klon tepat
        // membuat VMOSCloud1, lalu grid Alat/basic/1 saja. Verify
        // lama incomplete read1 berputar dan prefs tetap kosong.
        // Grid pendek satu jendela yang stabil adalah inventory
        // lengkap {1}; exact sole addition dari baseline {} lulus
        // dan continuation manual 1-40 berikutnya adalah 2.
        assertTrue(CloneLogic.cloneBasicFirstRowProof(
                true, 306, 370, 118, 306));
        assertTrue(CloneLogic.cloneScanBottomWindowProof(
                false, true, 370, 1184, 32, false, true));
        assertTrue(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1), true,
                false, false, false, 2, 900L));
        assertTrue(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(), set(), true,
                false, false, false, 2, 900L));
        assertTrue(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1, 2, 3), set(1, 2, 3), true,
                false, false, false, 3, 1000L));
        assertTrue(CloneLogic.cloneScanJourneyCompleteProof(
                true, true, true, set(1), true,
                false, false, false));
        assertEquals(CloneLogic.CLONE_VERIFY_EXACT,
                CloneLogic.cloneVerifyDecision(
                        set(), true, set(1), 1));
        assertEquals(1, CloneLogic.highest(set(1)));
        assertEquals(2, CloneLogic.nextNumber(set(1)));
        assertEquals(2, CloneLogic.job1Continuation(
                set(1), 1, CloneLogic.AUTO_MAX));

        // Grid panjang/scrolled/partial tidak dilemahkan: journey
        // melebihi jendela terlihat, celah nomor, basic bukan
        // baris pertama, bawah belum terbukti, host/konteks lemah,
        // duplikat, truncasi, lompatan, atau belum stabil ditolak.
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1, 2), true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1, 2), set(1), true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(2), set(2), true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1, 3), set(1, 3), true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, false, set(1), set(1), true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1), false,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                false, true, true, set(1), set(1), true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, false, true, set(1), set(1), true,
                false, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1), true,
                true, false, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1), true,
                false, true, false, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1), true,
                false, false, true, 3, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1), true,
                false, false, false, 1, 1000L));
        assertFalse(CloneLogic.cloneShortGridCompleteProof(
                true, true, true, set(1), set(1), true,
                false, false, false, 2, 899L));
    }

    @Test
    public void cloud280RecreatedCloneStaleStatus() {
        // Cloud 2.0.80: dua bukti P1 exact (basic+1 -> 40 dan
        // basic-only -> 1-40, tanpa 41), tetapi clone baru murni
        // masih mewarisi status incarnation lama: Selesai
        // 13,16,19-24,40; Dikerjakan 15; Menunggu 17-18. Hapus
        // massal yang terbukti scan lengkap basic-only mereset
        // semua nomor yang hilang.
        TreeSet<Integer> full = upToExcept(40);
        assertEquals(full, CloneLogic.job2ResetNumbers(
                full, set(), true));
        // Buat ulang satu per satu (sole addition/manual addition):
        // nomor yang muncul lagi sesudah tercatat tidak ada juga
        // incarnation baru dan status lamanya tidak boleh hidup.
        assertEquals(set(1), CloneLogic.job2ResetNumbers(
                set(), set(1), true));
        assertEquals(set(13), CloneLogic.job2ResetNumbers(
                upToExcept(12), upToExcept(13), true));
        assertEquals(set(40), CloneLogic.job2ResetNumbers(
                upToExcept(39), full, true));
        // Penghapusan sebagian: hanya nomor hilang yang direset,
        // clone yang tetap ada mempertahankan statusnya.
        assertEquals(set(15, 17, 18), CloneLogic.job2ResetNumbers(
                full, upToExcept(40, 15, 17, 18), true));
        // Sync biasa inventory sama: tidak ada reset.
        assertEquals(set(), CloneLogic.job2ResetNumbers(
                full, upToExcept(40), true));
        assertEquals(set(), CloneLogic.job2ResetNumbers(
                set(), set(), true));
        // Snapshot sebelum belum dikenal bukan bukti ketiadaan:
        // pindai lengkap pertama tidak mereset status clone yang
        // memang sudah ada.
        assertEquals(set(), CloneLogic.job2ResetNumbers(
                set(), full, false));
        assertEquals(set(), CloneLogic.job2ResetNumbers(
                full, set(), false));
    }

    @Test
    public void cloud281AccountPageSession() {
        // Reset: baseline otoritatif kosong, union parsial sudah
        // memuat lagi 1-40 hasil buat ulang; diff wajib terhadap
        // baseline otoritatif agar Selesai lama 13 ikut tereset.
        TreeSet<Integer> full = upToExcept(40);
        assertEquals(full, CloneLogic.job2ResetNumbers(
                set(), full, true));
        assertTrue(CloneLogic.job2ResetNumbers(
                set(), full, true).contains(13));
        // Halaman akun VMOS16: email exact + penanda akun.
        assertTrue(CloneLogic.vmosAccountMarkerText("Akun saya"));
        assertTrue(CloneLogic.vmosAccountMarkerText("Keluar"));
        assertTrue(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, false, false, false, false, false));
        // Tanpa transisi exact/email exact/penanda: bukan sesi.
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                false, true, true, false, false, false, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, false, true, false, false, false, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, false, false, false, false, false, false));
        // Auth/grid/captcha/error/email lain menolak.
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, true, false, false, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, false, true, false, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, false, false, true, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, false, false, false, true, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, false, false, false, false, true));
        // Sesudah MASUK: halaman akun adalah halaman berikutnya sah.
        assertEquals(CloneLogic.LOGIN_VERIFY_SUCCESS,
                CloneLogic.loginVerifyDecision(true, false, false,
                        true, false, 2, 1200L, false));
    }

    @Test
    public void cloud282MilikSayaAlreadyLogin() {
        // Halaman Milik Saya16: penanda Indonesia ini akar stuck
        // 2.0.82; email exact non-editable + transisi exact selesai
        // walau jendela guest kalah foreground (foreground bukan
        // parameter bukti; package adoptable dijaga pemanggil).
        assertTrue(CloneLogic.vmosAccountMarkerText("Milik Saya"));
        assertTrue(CloneLogic.vmosHomeMarkerText("Milik Saya"));
        assertTrue(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, false, false, false, false, false));
        // Tanpa transisi/email/penanda atau ada blocker: tetap bukan.
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                false, true, true, false, false, false, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, false, false, false, false, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, true, false, false, false, false));
        assertFalse(CloneLogic.vmosAccountSessionEvidence(
                true, true, true, false, false, false, false, true));
        // Status16 Menunggu giliran/Dikerjakan sesudah resync saat
        // mesin tidak aktif adalah basi; status akhir tetap sah.
        assertTrue(CloneLogic.job2TransientStatus("Menunggu giliran"));
        assertTrue(CloneLogic.job2TransientStatus("Dikerjakan"));
        assertFalse(CloneLogic.job2TransientStatus("Menunggu pemeriksaan"));
        assertFalse(CloneLogic.job2TransientStatus("Selesai"));
        assertFalse(CloneLogic.job2TransientStatus("Gagal"));
        assertFalse(CloneLogic.job2TransientStatus(""));
    }

    @Test
    public void cloud283Range39PasswordChanged() {
        // Rentang murni 39-40 cloud 2.0.83: setup exact, 39 dibuka,
        // email exact, close-kb, lalu halaman sandi berubah tetapi
        // waiting sesi belum pasti dan Lanjut tidak maju. Halaman
        // berikutnya image-only/WebView dalam sesi exact adalah
        // bukti perubahan; identitasnya tidak dituntut Joshua.
        boolean changed = CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, true,
                false, false, false);
        assertTrue(changed);
        assertEquals(CloneLogic.LOGIN_VERIFY_SUCCESS,
                CloneLogic.loginVerifyDecision(true, false, false,
                        changed, false, 2, 1200L, false));
        // Waiting Lanjut wajib kembali verifikasi menetap, bukan
        // baca ulang halaman login yang membuat rentang berputar.
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_VERIFY,
                CloneLogic.passwordWaitingChoiceRoute(
                        "verify", "lanjut", true, true,
                        false, false, false, false, false, false,
                        true, changed));
        // Sukses 39 lanjut exact ke 40; sukses 40 menghabiskan antrean.
        java.util.List<Integer> queue = java.util.Arrays.asList(39, 40);
        int nextIndex = CloneLogic.job2NextQueueIndex(0, queue.size());
        assertEquals(1, nextIndex);
        assertEquals(40, (int) queue.get(nextIndex));
        assertEquals(-1, CloneLogic.job2NextQueueIndex(1, queue.size()));
        // Blocker tetap menolak: auth/grid/captcha-kode/dialog
        // asing/email lain/tanpa konteks/konten/kontinuitas sesi.
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, true, false, true,
                false, false, false));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, false, true, true,
                false, false, false));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, true,
                true, false, false));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, true,
                false, true, false));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, true,
                false, false, true));
        assertFalse(CloneLogic.loginNextPageEvidence(
                false, true, false, false, false, true,
                false, false, false));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, false, false, false, false, true,
                false, false, false));
        assertFalse(CloneLogic.loginNextPageEvidence(
                true, true, false, false, false, false,
                false, false, false));
        // Tanpa latch masked, waiting tidak boleh verifikasi sukses.
        assertEquals(CloneLogic.WAIT_PASS_CHOICE_READ,
                CloneLogic.passwordWaitingChoiceRoute(
                        "verify", "lanjut", true, true,
                        false, false, false, false, false, false,
                        false, changed));
        // Close-kb: tombol jelas langsung submit; Back terbatas dua
        // kali lalu waiting, tidak diam memperpanjang deadline.
        assertEquals(CloneLogic.KEYBOARD_CLOSE_SUBMIT,
                CloneLogic.keyboardCloseDecision(true, false, 0, true, false));
        assertEquals(CloneLogic.KEYBOARD_CLOSE_BACK,
                CloneLogic.keyboardCloseDecision(true, false, 0, false, false));
        assertEquals(CloneLogic.KEYBOARD_CLOSE_BACK,
                CloneLogic.keyboardCloseDecision(true, true, 1, false, false));
        assertEquals(CloneLogic.KEYBOARD_CLOSE_WAITING,
                CloneLogic.keyboardCloseDecision(true, true, 2, false, false));
    }

    @Test
    public void cloud284SemuaPerangkat39() {
        // Rentang 39 cloud 2.0.84: clone exact terbuka langsung
        // "Semua Perangkat (0)" ber-root host, overlay "Aku buka
        // VMOSCloud39" >2 menit, log promo UNKNOWN/root host
        // berulang, tanpa refill/MASUK, rerun sama. Riwayat
        // Selesai belum ada karena run sebelumnya waiting verifikasi.
        assertTrue(CloneLogic.vmosDeviceListMarkerText(
                "Semua Perangkat (0)"));
        assertTrue(CloneLogic.vmosDeviceListMarkerText(
                "Semua Perangkat (12)"));
        assertTrue(CloneLogic.vmosDeviceListMarkerText(
                "Semua Perangkat"));
        assertTrue(CloneLogic.vmosHomeMarkerText(
                "Semua Perangkat (0)"));
        assertTrue(CloneLogic.vmosAccountMarkerText(
                "Semua Perangkat (0)"));
        assertFalse(CloneLogic.vmosDeviceListMarkerText("Perangkat"));
        assertFalse(CloneLogic.vmosDeviceListMarkerText(
                "Semua Perangkat saya"));
        assertFalse(CloneLogic.vmosDeviceListMarkerText(
                "Tambah perangkat"));
        assertFalse(CloneLogic.vmosDeviceListMarkerText(null));

        // Menetap singkat lalu selesai exact dan lanjut 40; tanpa
        // riwayat lama tetap sah karena judul perangkat spesifik.
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_WAIT,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, false, false, false, false, false,
                        2, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_WAIT,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 1799L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_DONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L));
        java.util.List<Integer> queue = java.util.Arrays.asList(39, 40);
        int nextIndex = CloneLogic.job2NextQueueIndex(0, queue.size());
        assertEquals(40, (int) queue.get(nextIndex));

        // Home dengan penanda lain + perangkat + pasangan exact
        // selesai; tanpa pasangan exact tetap tanya.
        assertEquals(CloneLogic.HOME_COMPLETION_DONE,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, false, false, false, false, true, true));
        assertEquals(CloneLogic.HOME_COMPLETION_ASK,
                CloneLogic.homeCompletionDecision(
                        true, true, false, false, false,
                        false, false, false, false, false, false, true));

        // Tanpa transisi/pasangan/kontinuitas/marker/konten, atau
        // blocker se-scope apa pun: bukan selesai ditebak.
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        false, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, false, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, false, true, true,
                        false, false, false, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, false, true,
                        false, false, false, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, false,
                        false, false, false, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        true, false, false, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, true, false, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                        CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, false, true, false, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, false, false, true, false, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, false, false, false, true, false,
                        3, 1800L));
        assertEquals(CloneLogic.ALREADY_LOGGED_IN_NONE,
                CloneLogic.alreadyLoggedInDevicePageDecision(
                        true, true, true, true, true,
                        false, false, false, false, false, true,
                        3, 1800L));

        // Promo utuh di atas halaman perangkat: bukti perangkat
        // menggantikan fokus guest untuk dismiss sekali sesudah
        // menetap; judul perangkat bukan teks promo, teks lain
        // tetap menolak lewat promoTextEmpty=false dari pemanggil.
        assertFalse(CloneLogic.promoTextBlocksDismiss(
                "Semua Perangkat (0)"));
        assertFalse(CloneLogic.promoTextBlocksDismiss("Milik Saya"));
        assertTrue(CloneLogic.promoTextBlocksDismiss("Promo spesial"));
        assertEquals(CloneLogic.PROMO_ACTIVITY_WAIT,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 2, 600L, 0L, false, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_DISMISS,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, false, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, false,
                        false, false, false, false, false, false,
                        false, 3, 1800L, 0L, false, true));
        assertEquals(CloneLogic.PROMO_ACTIVITY_NONE,
                CloneLogic.promoActivityDecision(
                        true, false, true, true, true, true, true,
                        false, true, false, false, false, false,
                        false, 3, 1800L, 0L, false, true));
    }

    @Test
    public void cloud285RewardsPopup39() {
        // Rentang 39 cloud 2.0.85: popup Exclusive Rewards/Join Now
        // image-only tanpa node teks sesudah fill-email exact/
        // close-kb, stuck tidak selesai dan tidak lanjut 40.
        // Rewards tanpa pager: wadah/gambar besar terpusat + close
        // kecil bawah-tengah atau kanan-atas wadah.
        int[] container = {66, 175, 654, 995};
        int[] image = {66, 175, 654, 995};
        int[] closeBottom = {333, 1023, 387, 1077};
        int[] closeTopRight = {576, 191, 630, 245};
        assertTrue(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, container, image, closeBottom));
        assertTrue(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, container, null, closeTopRight));
        assertTrue(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, null, image, closeBottom));
        // Gambar kecil, close besar/jauh, wadah-gambar tidak
        // tumpang tindih: bukan popup rewards yang boleh diketuk.
        assertFalse(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, null, new int[]{260, 500, 460, 700},
                closeBottom));
        assertFalse(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, container, image,
                new int[]{260, 1023, 460, 1123}));
        assertFalse(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, container, image,
                new int[]{40, 1023, 94, 1077}));
        assertFalse(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, container, new int[]{66, 1000, 654, 1270},
                closeBottom));
        assertFalse(CloneLogic.promoRewardsStructureEvidence(
                720, 1280, null, null, closeBottom));

        // Sebelum MASUK (close-kb/wait-pass): menetap lalu dismiss
        // tepat sekali; auth di bawah popup bukan blocker, tahap
        // asal lanjut tanpa refill/submit ulang.
        assertEquals(CloneLogic.PROMO_STAGE_WAIT,
                CloneLogic.promoStageDecision(
                        false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        2, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_DISMISS,
                CloneLogic.promoStageDecision(
                        false, true, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L, 0L));
        // Sudah dismiss: tunggu halaman bawah, tidak dismiss ulang.
        assertEquals(CloneLogic.PROMO_STAGE_WAIT,
                CloneLogic.promoStageDecision(
                        false, true, true, true, true, true,
                        false, false, false, false, false, true,
                        3, 1800L, 5000L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        false, true, true, true, true, true,
                        false, false, false, false, false, true,
                        3, 1800L, 10000L));

        // Sesudah MASUK dan halaman sandi berubah: popup itu
        // halaman berikutnya, sukses lanjut 40 tanpa dismiss/
        // refill/MASUK ulang. Auth masih tampil: dismiss sekali
        // lalu verifikasi bawah yang memutuskan, bukan sukses.
        assertEquals(CloneLogic.PROMO_STAGE_WAIT,
                CloneLogic.promoStageDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, false, false,
                        1, 1200L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_SUCCESS,
                CloneLogic.promoStageDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, false, false,
                        2, 1200L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_DISMISS,
                CloneLogic.promoStageDecision(
                        true, true, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L, 0L));
        java.util.List<Integer> queue = java.util.Arrays.asList(39, 40);
        assertEquals(40, (int) queue.get(
                CloneLogic.job2NextQueueIndex(0, queue.size())));

        // Tanpa sesi/email exact/struktur/teks kosong, atau blocker
        // grid/captcha/error/dialog asing/email lain: tidak ada
        // dismiss/sukses ditebak di tahap mana pun.
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        false, false, true, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        false, true, false, true, true, true,
                        false, false, false, false, false, false,
                        3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        true, true, true, false, true, false,
                        false, false, false, false, false, false,
                        2, 1200L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        true, true, true, true, false, false,
                        false, false, false, false, false, false,
                        2, 1200L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        false, true, true, true, true, true,
                        true, false, false, false, false, false,
                        3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        false, true, true, true, true, true,
                        false, true, false, false, false, false,
                        3, 1800L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        true, true, true, true, true, false,
                        false, false, true, false, false, false,
                        2, 1200L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        true, true, true, true, true, false,
                        false, false, false, true, false, false,
                        2, 1200L, 0L));
        assertEquals(CloneLogic.PROMO_STAGE_NONE,
                CloneLogic.promoStageDecision(
                        true, true, true, true, true, false,
                        false, false, false, false, true, false,
                        2, 1200L, 0L));
    }
}
