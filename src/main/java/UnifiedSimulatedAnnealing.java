import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

public class UnifiedSimulatedAnnealing {

  // --- Inner Classes for State Representation ---

  static class OutputPatient {
    String id;
    int pIndex; // Index in IHTP_Input (for fast lookup)
    Integer assignedDay; // null if unassigned
    String assignedRoom;
    String assignedTheater;
    // Cache helpers
    int rIndex = -1;
    int tIndex = -1;

    public OutputPatient copy() {
      OutputPatient op = new OutputPatient();
      op.id = this.id;
      op.pIndex = this.pIndex;
      op.assignedDay = this.assignedDay;
      op.assignedRoom = this.assignedRoom;
      op.assignedTheater = this.assignedTheater;
      op.rIndex = this.rIndex;
      op.tIndex = this.tIndex;
      return op;
    }
  }

  static class OutputNurse {
    String id;
    int nIndex;
    // Map shift index (global) to list of rooms
    Map<Integer, List<String>> assignments = new HashMap<>();

    public OutputNurse copy() {
      OutputNurse on = new OutputNurse();
      on.id = this.id;
      on.nIndex = this.nIndex;
      for (Map.Entry<Integer, List<String>> entry : this.assignments.entrySet()) {
        on.assignments.put(entry.getKey(), new ArrayList<>(entry.getValue()));
      }
      return on;
    }
  }

  static class SolutionState {
    List<OutputPatient> patients = new ArrayList<>();
    List<OutputNurse> nurses = new ArrayList<>();

    // --- Helper Structures for O(1) Constraint Checking ---
    // Room usage: [room][day] -> List of Patient Indices
    List<Integer>[][] roomDayOccupancy;

    // Nurse Load: [nurse][shift] -> load
    int[][] nurseShiftLoad;

    // Nurse Location: [room][shift] -> nurseIndex (-1 if none)
    int[][] roomShiftNurse;

    // Surgeon Load: [surgeon][day] -> load (minutes)
    int[][] surgeonDayLoad;
    // OT Load: [theater][day] -> load (minutes)
    int[][] operatingTheaterDayLoad;

    double softCost = 0.0;
    int hardViolations = 0;

    public SolutionState(int R, int D, int N, int S, int Surg, int T) {
      roomDayOccupancy = new ArrayList[R][D];
      for (int r = 0; r < R; r++)
        for (int d = 0; d < D; d++)
          roomDayOccupancy[r][d] = new ArrayList<>();

      nurseShiftLoad = new int[N][S]; // S is total shifts
      roomShiftNurse = new int[R][S];
      for (int r = 0; r < R; r++)
        Arrays.fill(roomShiftNurse[r], -1);

      surgeonDayLoad = new int[Surg][D];
      operatingTheaterDayLoad = new int[T][D];
    }

    // Deep Copy
    public SolutionState copy(int R, int D, int N, int S, int Surg, int T) {
      SolutionState s = new SolutionState(R, D, N, S, Surg, T);
      for (OutputPatient p : this.patients)
        s.patients.add(p.copy());
      for (OutputNurse n : this.nurses)
        s.nurses.add(n.copy());
      s.softCost = this.softCost;
      s.hardViolations = this.hardViolations;

      // Deep copy helpers
      for (int r = 0; r < R; r++)
        for (int d = 0; d < D; d++)
          s.roomDayOccupancy[r][d].addAll(this.roomDayOccupancy[r][d]);

      for (int n = 0; n < N; n++)
        System.arraycopy(this.nurseShiftLoad[n], 0, s.nurseShiftLoad[n], 0, S);

      for (int r = 0; r < R; r++)
        System.arraycopy(this.roomShiftNurse[r], 0, s.roomShiftNurse[r], 0, S);

      for (int surg = 0; surg < Surg; surg++)
        System.arraycopy(this.surgeonDayLoad[surg], 0, s.surgeonDayLoad[surg], 0, D);

      for (int t = 0; t < T; t++)
        System.arraycopy(this.operatingTheaterDayLoad[t], 0, s.operatingTheaterDayLoad[t], 0, D);

      return s;
    }
  }

  static class SoftConstraintBreakdown {
      double roomAgeMix;
      double roomSkillLevel;
      double continuityOfCare;
      double excessiveNurseWorkload;
      double openOperatingTheater;
      double surgeonTransfer;
      double patientDelay;
      double unscheduledOptional;

      double total() {
          return roomAgeMix
                  + roomSkillLevel
                  + continuityOfCare
                  + excessiveNurseWorkload
                  + openOperatingTheater
                  + surgeonTransfer
                  + patientDelay
                  + unscheduledOptional;
      }
  }

  // --- Main Fields ---
  private IHTP_Input input;
  private SolutionState currentState;
  private SolutionState bestState;
  private Random rand = new Random(42); // Seed for reproducibility
  private int R, D, N, S, T, P;
  private String outputFilePath; // Added

  // Soft Constraint Weights
  private int w_age, w_skill, w_cont, w_load, w_ot, w_trans, w_delay, w_opt;

  public UnifiedSimulatedAnnealing(String instanceFile, String solutionFile, String outputFilePath) throws IOException {
    this.outputFilePath = outputFilePath;
    // 1. Load Input
    this.input = new IHTP_Input(instanceFile);
    this.P = input.Patients();
    this.R = input.Rooms();
    this.D = input.Days();
    this.N = input.Nurses();
    this.S = input.Shifts(); // Total shifts (Days * ShiftsPerDay)
    this.T = input.OperatingTheaters();

    // Parse Weights
    JSONObject json = new JSONObject(new JSONTokener(new FileReader(instanceFile)));
    JSONObject weights = json.getJSONObject("weights");
    w_age = weights.getInt("room_mixed_age");
    w_skill = weights.getInt("room_nurse_skill");
    w_cont = weights.getInt("continuity_of_care");
    w_load = weights.getInt("nurse_eccessive_workload");
    w_ot = weights.getInt("open_operating_theater");
    w_trans = weights.getInt("surgeon_transfer");
    w_delay = weights.getInt("patient_delay");
    w_opt = weights.getInt("unscheduled_optional");

    // 2. Load Initial Solution
    loadSolution(solutionFile);

    // 3. Initialize Helper Structures
    rebuildHelpers(currentState);

    // 4. Initial Full Eval
    evaluateFull(currentState);

    // Snapshot initial evaluation
    this.initialSoftCost = currentState.softCost;
    this.initialHardViolations = currentState.hardViolations;

    this.bestState = currentState.copy(R, D, N, S, input.Surgeons(), T);
  }


  // Simulated Annealing parameters.
  private double initialTemperature = 5000;
  private double finalTemperature = 0.1;
  private int timeLimitSeconds = 600;
  private double coolingRate = 0.9999;

  // Periodic reheating: reset the SA temperature at fixed intervals.
  private boolean reheatingEnabled = true;
  private long reheatingIntervalMillis = 200_000L;

  public void setReheatingEnabled(boolean enabled) {
    this.reheatingEnabled = enabled;
  }

  public void setReheatingIntervalSeconds(long seconds) {
    if (seconds <= 0)
      throw new IllegalArgumentException("Reheating interval must be positive");
    this.reheatingIntervalMillis = Math.multiplyExact(seconds, 1000L);
  }
  // Unified SA Branch A: theater bundles, nurse shift rebuild, room-age cohort,
  // optional pair packing, surgeon-day batch pull.
  // Unified SA Branch B: related-patient ruin/recreate, nurse multi-shift rethread,
  // surgeon-day rephase, optional-portfolio reconstruction.
  // Branch A PS=1; Branch B uses macro-aware adaptive PS=1/2/4.
  private enum NeighborhoodStrategy {
    INTENSIFICATION,
    DIVERSIFICATION
  }


  // =====================================================================
  // Unified neighborhood pool: five intensification and four diversification operators.
  // A = constructive / low-disruption, B = structured ruin-and-recreate.
  // Each candidate is rechecked by evaluateFull BEFORE admission to the search.
  // =====================================================================
  private int intensificationNurseRooms = 5;
  private int intensificationCohortMax = 4;
  private int intensificationOptionalMax = 2;
  private int diversificationDestroyCount = 4;
  private int diversificationRepairSamples = 5;
  private int diversificationNurseBlockShifts = 9;
  private int diversificationPortfolioRemove = 2;

  /** Index-based macro move: does not capture OutputPatient objects on old states. */
  private static final class PatientPatch {
    final int pid, day, room, theater;
    PatientPatch(int p, int d, int r, int t) {
      pid=p; day=d; room=r; theater=t;
    }
  }
  private static final class NursePatch {
    final int shift, room, nurse;
    NursePatch(int s, int r, int n) { shift=s; room=r; nurse=n; }
  }

  private void setPatientPatch(SolutionState state, PatientPatch change) {
    OutputPatient p=state.patients.get(change.pid);
    if (p.assignedDay != null) {
      for (int d=p.assignedDay; d<Math.min(D,p.assignedDay+input.PatientLengthOfStay(change.pid)); d++)
        state.roomDayOccupancy[p.rIndex][d].remove((Integer) change.pid);
    }
    if (change.day < 0) {
      p.assignedDay=null; p.assignedRoom=null; p.assignedTheater=null;
      p.rIndex=-1; p.tIndex=-1;
    } else {
      p.assignedDay=change.day;
      p.rIndex=change.room; p.tIndex=change.theater;
      p.assignedRoom=input.RoomId(change.room);
      p.assignedTheater=input.OperatingTheaterId(change.theater);
      for (int d=change.day; d<Math.min(D,change.day+input.PatientLengthOfStay(change.pid)); d++)
        state.roomDayOccupancy[change.room][d].add(change.pid);
    }
  }

  /** Both nurse representations must stay synchronized (required by evaluateFull). */
  private void setNursePatch(SolutionState state, NursePatch change) {
    int old=state.roomShiftNurse[change.room][change.shift];
    if (old == change.nurse) return;
    String roomId=input.RoomId(change.room);
    if (old >= 0) {
      List<String> oldRooms=state.nurses.get(old).assignments.get(change.shift);
      if (oldRooms != null) oldRooms.remove(roomId);
    }
    if (change.nurse >= 0) {
      List<String> newRooms=state.nurses.get(change.nurse).assignments
          .computeIfAbsent(change.shift, k -> new ArrayList<>());
      if (!newRooms.contains(roomId)) newRooms.add(roomId);
    }
    state.roomShiftNurse[change.room][change.shift]=change.nurse;
  }

  class MacroMove extends Move {
    final List<PatientPatch> patients=new ArrayList<>();
    final List<NursePatch> nurses=new ArrayList<>();
    final List<PatientPatch> undoPatients=new ArrayList<>();
    final List<NursePatch> undoNurses=new ArrayList<>();
    boolean used=false;

    MacroMove patient(int pid, int day, int room, int theater) {
      patients.add(new PatientPatch(pid,day,room,theater)); return this;
    }
    MacroMove nurse(int shift, int room, int nurse) {
      nurses.add(new NursePatch(shift,room,nurse)); return this;
    }
    boolean empty() { return patients.isEmpty() && nurses.isEmpty(); }
    void apply(SolutionState state) {
      if (used) throw new IllegalStateException("Macro move already applied");
      used=true;
      // Simultaneous batch is represented by sequential mutations on a private copy.
      for (PatientPatch patch: patients) {
        OutputPatient old=state.patients.get(patch.pid);
        undoPatients.add(new PatientPatch(patch.pid, old.assignedDay == null ? -1 : old.assignedDay,
            old.rIndex, old.tIndex));
        setPatientPatch(state,patch);
      }
      for (NursePatch patch: nurses) {
        undoNurses.add(new NursePatch(patch.shift,patch.room,
            state.roomShiftNurse[patch.room][patch.shift]));
        setNursePatch(state,patch);
      }
    }
    void undo(SolutionState state) {
      if (!used) return;
      for (int i=undoNurses.size()-1;i>=0;i--) setNursePatch(state,undoNurses.get(i));
      for (int i=undoPatients.size()-1;i>=0;i--) setPatientPatch(state,undoPatients.get(i));
      undoNurses.clear(); undoPatients.clear(); used=false;
    }
  }

  private int roomWork(SolutionState state, int room, int shift) {
    int day=shift/input.ShiftsPerDay();
    int work=0;
    for (int id: state.roomDayOccupancy[room][day]) {
      if (id < P) {
        int rel=shift-state.patients.get(id).assignedDay*input.ShiftsPerDay();
        if (rel >= 0 && rel < input.PatientLengthOfStay(id)*input.ShiftsPerDay())
          work += input.PatientWorkloadProduced(id,rel);
      } else work += input.OccupantWorkloadProduced(id-P,shift);
    }
    return work;
  }

  private double nurseRoomPenalty(SolutionState state,int room,int shift,int nurse) {
    double penalty=0;
    for (int id:state.roomDayOccupancy[room][shift/input.ShiftsPerDay()]) {
      int required;
      if (id < P) {
        int rel=shift-state.patients.get(id).assignedDay*input.ShiftsPerDay();
        required=input.PatientSkillLevelRequired(id,rel);
      } else required=input.OccupantSkillLevelRequired(id-P,shift);
      penalty += Math.max(0,required-input.NurseSkillLevel(nurse))*w_skill;
    }
    return penalty;
  }

  /** A1: surgeon-specific theater consolidation as a surgery BUNDLE. */
  private Move intensificationTheaterBundle() {
    if (T<2 || P==0) return null;
    for (int attempt=0; attempt<16; attempt++) {
      OutputPatient anchor=currentState.patients.get(rand.nextInt(P));
      if (anchor.assignedDay==null) continue;
      int day=anchor.assignedDay, surgeon=input.PatientSurgeon(anchor.pIndex);
      int src=anchor.tIndex;
      List<Integer> pack=new ArrayList<>(); int duration=0;
      for (OutputPatient p:currentState.patients) {
        if (p.assignedDay != null && p.assignedDay == day && p.tIndex == src
            && input.PatientSurgeon(p.pIndex)==surgeon) {
          pack.add(p.pIndex); duration+=input.PatientSurgeryDuration(p.pIndex);
        }
      }
      if (pack.isEmpty()) continue;
      List<Integer> targets=new ArrayList<>();
      for (int t=0;t<T;t++) if (t!=src && currentState.operatingTheaterDayLoad[t][day]+duration
          <=input.OperatingTheaterAvailability(t,day)) targets.add(t);
      if (targets.isEmpty()) continue;
      // Prefer a theater already active for this surgeon; otherwise any active theater.
      targets.sort((a,b) -> Integer.compare(
          theaterTargetRank(currentState,surgeon,day,b),
          theaterTargetRank(currentState,surgeon,day,a)));
      int t=targets.get(Math.min(rand.nextInt(Math.min(2,targets.size())),targets.size()-1));
      MacroMove move=new MacroMove();
      for (int pid:pack) {
        OutputPatient p=currentState.patients.get(pid);
        move.patient(pid,day,p.rIndex,t);
      }
      return move;
    }
    return null;
  }
  private int theaterTargetRank(SolutionState st,int surgeon,int day,int theater) {
    int score=st.operatingTheaterDayLoad[theater][day]>0?1:0;
    for (OutputPatient p:st.patients) if (p.assignedDay!=null && p.assignedDay==day
        && p.tIndex==theater && input.PatientSurgeon(p.pIndex)==surgeon) { score+=10; break; }
    return score;
  }

  /** A2: rebuild the workload/skill distribution of a BUNDLE of rooms in one shift. */
  private Move intensificationNurseShiftRebalance() {
    if (N==0 || R==0) return null;
    for (int attempt=0; attempt<9; attempt++) {
      int shift=rand.nextInt(S), day=shift/input.ShiftsPerDay();
      List<Integer> rooms=new ArrayList<>(), nurses=new ArrayList<>();
      for (int r=0;r<R;r++) if (!currentState.roomDayOccupancy[r][day].isEmpty()) rooms.add(r);
      for (int n=0;n<N;n++) if (input.IsNurseWorkingInShift(n,shift)) nurses.add(n);
      if (rooms.size()<2 || nurses.size()<2) continue;
      Collections.shuffle(rooms,rand);
      rooms=new ArrayList<>(rooms.subList(0,Math.min(intensificationNurseRooms,rooms.size())));
      final int s=shift;
      rooms.sort((a,b) -> Integer.compare(roomWork(currentState,b,s), roomWork(currentState,a,s)));
      int[] load=new int[N];
      for (int n=0;n<N;n++) load[n]=currentState.nurseShiftLoad[n][shift];
      for (int r:rooms) {
        int old=currentState.roomShiftNurse[r][shift];
        if (old>=0) load[old]-=roomWork(currentState,r,shift);
      }
      MacroMove move=new MacroMove();
      for (int r:rooms) {
        int work=roomWork(currentState,r,shift);
        int chosen=-1; double best=Double.POSITIVE_INFINITY;
        for (int n:nurses) {
          double skill=nurseRoomPenalty(currentState,r,shift,n);
          double overload=(Math.max(0,load[n]+work-input.NurseMaxLoad(n,shift))
              -Math.max(0,load[n]-input.NurseMaxLoad(n,shift)))*w_load;
          double continuity=nurseContinuityHint(currentState,r,shift,n);
          double score=skill+overload+continuity+rand.nextDouble()*20;
          if (score<best) { best=score; chosen=n; }
        }
        if (chosen<0) break;
        if (chosen!=currentState.roomShiftNurse[r][shift]) move.nurse(shift,r,chosen);
        load[chosen]+=work;
      }
      if (!move.empty()) return move;
    }
    return null;
  }
  private double nurseContinuityHint(SolutionState st,int room,int shift,int nurse) {
    // Proxy only. The exact continuity objective is always checked in evaluateFull.
    int first=Math.max(0,shift-6), last=Math.min(S-1,shift+6);
    int matches=0;
    for (int s=first;s<=last;s++) if (s!=shift && st.roomShiftNurse[room][s]==nurse) matches++;
    return -matches*Math.max(1,w_cont)*0.15;
  }

  /** A3: move a same-age/same-sex COHORT simultaneously to another room. */
  private Move intensificationRoomCohortMigration() {
    if (R<2) return null;
    for (int attempt=0;attempt<24;attempt++) {
      OutputPatient anchor=currentState.patients.get(rand.nextInt(P));
      if (anchor.assignedDay==null) continue;
      int day=anchor.assignedDay, src=anchor.rIndex;
      List<Integer> residents=new ArrayList<>();
      for (int id:currentState.roomDayOccupancy[src][day]) if (id<P) residents.add(id);
      if (residents.isEmpty()) continue;
      int first=residents.get(rand.nextInt(residents.size()));
      List<Integer> cohort=new ArrayList<>();
      for (int id:residents) if (input.PatientGender(id)==input.PatientGender(first)
          && input.PatientAgeGroup(id)==input.PatientAgeGroup(first)) cohort.add(id);
      Collections.shuffle(cohort,rand);
      if (cohort.size()>intensificationCohortMax) cohort=new ArrayList<>(cohort.subList(0,intensificationCohortMax));
      int offset=rand.nextInt(R);
      for (int k=0;k<R;k++) {
        int dest=(offset+k)%R;
        if (dest==src || !cohortFits(currentState,cohort,dest)) continue;
        MacroMove move=new MacroMove();
        for (int id:cohort) {
          OutputPatient p=currentState.patients.get(id);
          move.patient(id,p.assignedDay,dest,p.tIndex);
        }
        // Jointly repair newly occupied but previously unstaffed room-shifts.
        boolean[] touched=new boolean[S];
        for (int id:cohort) {
          OutputPatient p=currentState.patients.get(id);
          for (int d=p.assignedDay;d<p.assignedDay+input.PatientLengthOfStay(id);d++)
            for (int shift=d*input.ShiftsPerDay();shift<(d+1)*input.ShiftsPerDay();shift++)
              touched[shift]=true;
        }
        for (int shift=0;shift<S;shift++) if (touched[shift]
            && currentState.roomShiftNurse[dest][shift]<0) {
          int nurse=coverageNurse(src,shift);
          if (nurse<0) { move=null;break; }
          move.nurse(shift,dest,nurse);
        }
        if (move!=null) return move;
      }
    }
    return null;
  }
  private int coverageNurse(int sourceRoom,int shift) {
    if (sourceRoom>=0) {
      int onSource=currentState.roomShiftNurse[sourceRoom][shift];
      if (onSource>=0 && input.IsNurseWorkingInShift(onSource,shift)) return onSource;
    }
    int candidate=-1,leastLoad=Integer.MAX_VALUE;
    for (int n=0;n<N;n++) if (input.IsNurseWorkingInShift(n,shift)
        && currentState.nurseShiftLoad[n][shift]<leastLoad) {
      candidate=n;leastLoad=currentState.nurseShiftLoad[n][shift];
    }
    return candidate;
  }

  private boolean cohortFits(SolutionState st,List<Integer> group,int dest) {
    int[] extra=new int[D];
    for (int pid:group) {
      OutputPatient p=st.patients.get(pid);
      if (p.assignedDay==null || input.IncompatibleRoom(pid,dest)
          || p.assignedDay+input.PatientLengthOfStay(pid)>D) return false;
      for (int d=p.assignedDay;d<p.assignedDay+input.PatientLengthOfStay(pid);d++) {
        extra[d]++;
        for (int old:st.roomDayOccupancy[dest][d]) {
          IHTP_Input.Gender g=old<P?input.PatientGender(old):input.OccupantGender(old-P);
          if (g!=input.PatientGender(pid)) return false;
        }
        for (int j=0;j<input.ShiftsPerDay();j++)
          if (st.roomShiftNurse[dest][d*input.ShiftsPerDay()+j]<0
              && coverageNurse(st.patients.get(pid).rIndex,
                  d*input.ShiftsPerDay()+j)<0) return false;
      }
    }
    for (int d=0;d<D;d++) if (st.roomDayOccupancy[dest][d].size()+extra[d]
        >input.RoomCapacity(dest)) return false;
    return true;
  }

  /** Choose a hard-valid optional placement, favoring rooms of a similar age and active theaters. */
  private PatientPatch findOptionalSlot(SolutionState state,int pid,int attempts) {
    if (state.patients.get(pid).assignedDay!=null) return null;
    int release=Math.max(0,input.PatientSurgeryReleaseDay(pid));
    int due=Math.min(D-input.PatientLengthOfStay(pid),input.PatientLastPossibleDay(pid));
    if (release>due) return null;
    PatientPatch best=null; double bestScore=Double.POSITIVE_INFINITY;
    for (int trial=0;trial<attempts;trial++) {
      int day=release+rand.nextInt(due-release+1);
      int room=rand.nextInt(R), theater=rand.nextInt(T);
      if (!isFeasiblePatientPlacement(state,state.patients.get(pid),day,room,theater)) continue;
      double score=(day-release)*w_delay;
      if (state.operatingTheaterDayLoad[theater][day]==0) score+=w_ot;
      for (int d=day;d<day+input.PatientLengthOfStay(pid);d++)
        for (int id:state.roomDayOccupancy[room][d]) {
          int age=id<P?input.PatientAgeGroup(id):input.OccupantAgeGroup(id-P);
          score+=Math.abs(input.PatientAgeGroup(pid)-age)*w_age*0.3;
        }
      score+=rand.nextDouble()*Math.max(1,w_age);
      if (score<bestScore) { bestScore=score; best=new PatientPatch(pid,day,room,theater); }
    }
    return best;
  }

  /** A4: jointly fill 1-2 optional admission slots instead of a blind single insertion. */
  private Move intensificationOptionalPairPacking(long deadline) {
    if (w_opt<=0) return null;
    List<Integer> optional=new ArrayList<>();
    for (OutputPatient p:currentState.patients)
      if (p.assignedDay==null && !input.PatientMandatory(p.pIndex)) optional.add(p.pIndex);
    if (optional.isEmpty()) return null;
    Collections.shuffle(optional,rand);
    SolutionState scratch=currentState.copy(R,D,N,S,input.Surgeons(),T);
    MacroMove move=new MacroMove();
    for (int i=0;i<Math.min(12,optional.size()) && move.patients.size()<intensificationOptionalMax
        && System.currentTimeMillis()<deadline;i++) {
      PatientPatch spot=findOptionalSlot(scratch,optional.get(i),75);
      if (spot==null) continue;
      setPatientPatch(scratch,spot);
      evaluateFull(scratch); // refresh surgery loads for the next patient
      if (scratch.hardViolations!=0) break;
      move.patient(spot.pid,spot.day,spot.room,spot.theater);
    }
    return move.empty()?null:move;
  }

  /** A5: move a surgeon-day BATCH earlier; not an earlier-admission single move. */
  private Move intensificationSurgeonDayPull() {
    if (D<2) return null;
    for (int attempt=0;attempt<20;attempt++) {
      OutputPatient anchor=currentState.patients.get(rand.nextInt(P));
      if (anchor.assignedDay==null || anchor.assignedDay<1) continue;
      int surgeon=input.PatientSurgeon(anchor.pIndex), day=anchor.assignedDay;
      List<Integer> group=new ArrayList<>();
      for (OutputPatient p:currentState.patients)
        if (p.assignedDay!=null && p.assignedDay==day
            && input.PatientSurgeon(p.pIndex)==surgeon) group.add(p.pIndex);
      if (group.isEmpty() || group.size()>6) continue;
      int newDay=day-1;
      MacroMove move=new MacroMove();
      boolean okay=true;
      for (int pid:group) {
        OutputPatient p=currentState.patients.get(pid);
        if (newDay<input.PatientSurgeryReleaseDay(pid)
            || newDay+input.PatientLengthOfStay(pid)>D) { okay=false;break; }
        move.patient(pid,newDay,p.rIndex,p.tIndex);
      }
      if (okay) return move;
    }
    return null;
  }

  /** B1: ruin-and-recreate a RELATED set of patients. All mandatories restored. */
  private Move diversificationRollingWindowRebuild(long deadline) {
    if (P==0) return null;
    for (int attempt=0;attempt<6 && System.currentTimeMillis()<deadline;attempt++) {
      OutputPatient seed=currentState.patients.get(rand.nextInt(P));
      if (seed.assignedDay==null) continue;
      List<Integer> pool=new ArrayList<>();
      int seedSurgeon=input.PatientSurgeon(seed.pIndex), seedRoom=seed.rIndex;
      for (OutputPatient p:currentState.patients) {
        if (p.assignedDay==null || Math.abs(p.assignedDay-seed.assignedDay)>3) continue;
        if (p.pIndex==seed.pIndex || input.PatientSurgeon(p.pIndex)==seedSurgeon || p.rIndex==seedRoom)
          pool.add(p.pIndex);
      }
      Collections.shuffle(pool,rand);
      pool.remove((Integer)seed.pIndex); pool.add(0,seed.pIndex);
      if (pool.size()>diversificationDestroyCount) pool=new ArrayList<>(pool.subList(0,diversificationDestroyCount));
      if (pool.size()<2) continue;
      SolutionState scratch=currentState.copy(R,D,N,S,input.Surgeons(),T);
      for (int pid:pool) setPatientPatch(scratch,new PatientPatch(pid,-1,-1,-1));
      evaluateFull(scratch); // invalid intermediate mandatory omissions are expected
      pool.sort((a,b)->Boolean.compare(input.PatientMandatory(b),input.PatientMandatory(a)));
      List<PatientPatch> rebuilt=new ArrayList<>();
      boolean success=true;
      for (int pid:pool) {
        OutputPatient old=currentState.patients.get(pid);
        PatientPatch chosen=findReconstructionSlot(scratch,pid,old,deadline);
        if (chosen==null) { success=false;break; }
        setPatientPatch(scratch,chosen);
        evaluateFull(scratch);
        rebuilt.add(chosen);
      }
      if (!success || scratch.hardViolations!=0) continue;
      MacroMove move=new MacroMove();
      int changed=0;
      for (PatientPatch p:rebuilt) {
        OutputPatient old=currentState.patients.get(p.pid);
        if (old.assignedDay!=p.day || old.rIndex!=p.room || old.tIndex!=p.theater) changed++;
        move.patient(p.pid,p.day,p.room,p.theater);
      }
      if (changed>0) return move;
    }
    return null;
  }
  private PatientPatch findReconstructionSlot(
      SolutionState scratch,int pid,OutputPatient old,long deadline) {
    int release=Math.max(0,input.PatientSurgeryReleaseDay(pid));
    int due=Math.min(D-input.PatientLengthOfStay(pid),input.PatientLastPossibleDay(pid));
    if (release>due) return null;
    PatientPatch best=null;double bestScore=Double.POSITIVE_INFINITY;
    // Explicitly consider the original assignment as fallback for restorability.
    int trials=Math.max(diversificationRepairSamples*40,60);
    for (int k=-1;k<trials && System.currentTimeMillis()<deadline;k++) {
      int day=k==-1?old.assignedDay : (rand.nextDouble()<0.60
          ? Math.max(release,Math.min(due,old.assignedDay+rand.nextInt(7)-3))
          :release+rand.nextInt(due-release+1));
      int room=k==-1?old.rIndex: (rand.nextDouble()<0.30?old.rIndex:rand.nextInt(R));
      int theater=k==-1?old.tIndex:(rand.nextDouble()<0.30?old.tIndex:rand.nextInt(T));
      if (day<release || day>due || !isFeasiblePatientPlacement(scratch,
          scratch.patients.get(pid),day,room,theater)) continue;
      double score=(day-release)*w_delay + (scratch.operatingTheaterDayLoad[theater][day]==0?w_ot:0);
      // Preserve some locality while allowing genuine structural changes.
      if (day!=old.assignedDay) score+=Math.max(1,w_delay)*0.05;
      if (room!=old.rIndex) score+=Math.max(1,w_age)*0.05;
      score+=rand.nextDouble()*Math.max(1,w_age);
      if (score<bestScore) { bestScore=score; best=new PatientPatch(pid,day,room,theater); }
    }
    return best;
  }

  /** B2: a multi-day NURSE CONTINUITY rethread, not a one-shift nurse swap. */
  private Move diversificationNurseTemporalBlock() {
    if (N==0 || S<3) return null;
    for (int attempt=0;attempt<15;attempt++) {
      int room=rand.nextInt(R), start=rand.nextInt(S);
      int end=Math.min(S,start+diversificationNurseBlockShifts);
      List<Integer> shifts=new ArrayList<>();
      for (int s=start;s<end;s++)
        if (!currentState.roomDayOccupancy[room][s/input.ShiftsPerDay()].isEmpty()) shifts.add(s);
      if (shifts.size()<2) continue;
      List<Integer> candidates=new ArrayList<>();
      final double[] score=new double[N];
      for (int n=0;n<N;n++) {
        int covered=0, different=0;double estimate=0;
        for (int ss:shifts) if (input.IsNurseWorkingInShift(n,ss)) {
          covered++;
          if (currentState.roomShiftNurse[room][ss]!=n) different++;
          estimate-=nurseRoomPenalty(currentState,room,ss,n);
          estimate-=nurseContinuityHint(currentState,room,ss,n);
        }
        // Require a genuine MULTI-SHIFT alternative, not an identity move.
        if (covered>=2 && different>=1) {
          score[n]=estimate+covered*Math.max(10,w_cont)+rand.nextDouble()*20;
          candidates.add(n);
        }
      }
      if (candidates.isEmpty()) continue;
      candidates.sort((a,b)->Double.compare(score[b],score[a]));
      int owner=candidates.get(rand.nextInt(Math.min(3,candidates.size())));
      MacroMove move=new MacroMove();
      for (int ss:shifts) {
        if (!input.IsNurseWorkingInShift(owner,ss)) continue;
        if (currentState.roomShiftNurse[room][ss]!=owner) move.nurse(ss,room,owner);
      }
      if (!move.empty()) return move;
    }
    return null;
  }

  /** B3: transpose ALL surgeries of one surgeon on two different days. */
  private Move diversificationSurgeonDayTranspose() {
    if (D<2) return null;
    for (int attempt=0;attempt<24;attempt++) {
      OutputPatient anchor=currentState.patients.get(rand.nextInt(P));
      if (anchor.assignedDay==null) continue;
      int surgeon=input.PatientSurgeon(anchor.pIndex);
      int dayA=anchor.assignedDay;
      List<Integer> possibleDays=new ArrayList<>();
      for (OutputPatient q:currentState.patients)
        if (q.assignedDay!=null && q.assignedDay!=dayA
            && input.PatientSurgeon(q.pIndex)==surgeon
            && !possibleDays.contains(q.assignedDay)) possibleDays.add(q.assignedDay);
      int dayB=rand.nextDouble()<0.60 && !possibleDays.isEmpty()
          ? possibleDays.get(rand.nextInt(possibleDays.size())):rand.nextInt(D);
      if (dayB==dayA) continue;
      MacroMove move=new MacroMove();int a=0,b=0;boolean valid=true;
      for (OutputPatient p:currentState.patients) {
        if (p.assignedDay==null || input.PatientSurgeon(p.pIndex)!=surgeon) continue;
        int to=p.assignedDay==dayA?dayB : (p.assignedDay==dayB?dayA:-1);
        if (to<0) continue;
        if (to<input.PatientSurgeryReleaseDay(p.pIndex)
            || to>input.PatientLastPossibleDay(p.pIndex)
            || to+input.PatientLengthOfStay(p.pIndex)>D) {valid=false;break;}
        move.patient(p.pIndex,to,p.rIndex,p.tIndex);
        if (p.assignedDay==dayA) a++; else b++;
      }
      // b=0 is a surgeon-day block rephasing into a currently empty target day.
      if (valid && a>0) return move;
    }
    return null;
  }

  /** B4: reconstruct the OPTIONAL portfolio, allowing costly optional releases. */
  private Move diversificationOptionalPortfolio(long deadline) {
    List<Integer> scheduled=new ArrayList<>(), unscheduled=new ArrayList<>();
    for (OutputPatient p:currentState.patients) if (!input.PatientMandatory(p.pIndex)) {
      if (p.assignedDay==null) unscheduled.add(p.pIndex);
      else scheduled.add(p.pIndex);
    }
    if (scheduled.isEmpty()) return null;
    Collections.shuffle(scheduled,rand);Collections.shuffle(unscheduled,rand);
    int removeCount=Math.min(diversificationPortfolioRemove,scheduled.size());
    SolutionState scratch=currentState.copy(R,D,N,S,input.Surgeons(),T);
    MacroMove move=new MacroMove();
    List<Integer> removed=new ArrayList<>();
    for (int i=0;i<removeCount;i++) {
      int pid=scheduled.get(i);
      setPatientPatch(scratch,new PatientPatch(pid,-1,-1,-1));
      removed.add(pid);
    }
    evaluateFull(scratch);
    List<Integer> insertionOrder=new ArrayList<>();
    // Diversify the optional portfolio by admitting outsiders first when possible.
    if (!unscheduled.isEmpty()) {
      insertionOrder.addAll(unscheduled.subList(0,Math.min(8,unscheduled.size())));
    }
    insertionOrder.addAll(removed);
    List<PatientPatch> newlyScheduled=new ArrayList<>();
    for (int pid:insertionOrder) {
      if (System.currentTimeMillis()>=deadline) break;
      PatientPatch spot;
      if (removed.contains(pid))
        spot=findReconstructionSlot(scratch,pid,currentState.patients.get(pid),deadline);
      else
        spot=findOptionalSlot(scratch,pid,70);
      if (spot==null) continue;
      setPatientPatch(scratch,spot);
      evaluateFull(scratch);
      newlyScheduled.add(spot);
      if (newlyScheduled.size()>=removeCount+2) break;
    }
    if (newlyScheduled.isEmpty()) return null;
    for (int pid:removed) move.patient(pid,-1,-1,-1);
    for (PatientPatch p:newlyScheduled) move.patient(p.pid,p.day,p.room,p.theater);
    // A removed optional may remain unscheduled. This is permitted, but all
    // obligatory patients remain intact, and the final full evaluator decides.
    boolean changed=false;
    for (int pid:removed) if (scratch.patients.get(pid).assignedDay==null) changed=true;
    if (!changed) for (PatientPatch p:newlyScheduled) {
      OutputPatient old=currentState.patients.get(p.pid);
      if (old.assignedDay==null || old.assignedDay!=p.day || old.rIndex!=p.room
          || old.tIndex!=p.theater) { changed=true; break; }
    }
    return changed?move:null;
  }

  private Move buildMacroMove(NeighborhoodStrategy strategy,int operator,long deadline) {
    if (strategy==NeighborhoodStrategy.INTENSIFICATION) {
      switch(operator) {
        case 0: return intensificationTheaterBundle();
        case 1: return intensificationNurseShiftRebalance();
        case 2: return intensificationRoomCohortMigration();
        case 3: return intensificationOptionalPairPacking(deadline);
        case 4: return intensificationSurgeonDayPull();
        default:return null;
      }
    }
    switch(operator) {
      case 0:return diversificationRollingWindowRebuild(deadline);
      case 1:return diversificationNurseTemporalBlock();
      case 2:return diversificationSurgeonDayTranspose();
      case 3:return diversificationOptionalPortfolio(deadline);
      default:return null;
    }
  }

  // Adaptive Neighborhood Selection (ANS) over the nine macro operators.
  // Feasible improvements increase an operator score; unavailable operators
  // receive negative feedback so useful alternatives are not starved.
  private boolean adaptiveNeighborhoodEnabled = true;
  private static final int A_OPERATORS = 5;
  private static final int B_OPERATORS = 4;
  private static final double ANS_MIN_PROBABILITY = 0.08;
  private static final double ANS_LEARNING_RATE = 0.15;
  private static final double ANS_REWARD_SCALE = 100.0;
  private static final double ANS_MIN_SCORE = 0.05;
  private static final double ANS_MAX_SCORE = 20.0;
  private final double[][] ansScore = {new double[A_OPERATORS],new double[B_OPERATORS]};
  private final long[][] ansAttempts = {new long[A_OPERATORS],new long[B_OPERATORS]};
  private final long[][] ansUnavailable = {new long[A_OPERATORS],new long[B_OPERATORS]};
  private final long[][] ansFeasible = {new long[A_OPERATORS],new long[B_OPERATORS]};
  private final long[][] ansImprovements = {new long[A_OPERATORS],new long[B_OPERATORS]};
  private final double[][] ansTotalGain = {new double[A_OPERATORS],new double[B_OPERATORS]};
  private int lastSelectedOperator = -1;
  private static final String[][] ANS_OPERATOR_NAMES = {
      {"A_THEATER_BUNDLE", "A_NURSE_SHIFT_REBUILD", "A_ROOM_COHORT", "A_OPTIONAL_PAIR", "A_SURGEON_BATCH_PULL"},
      {"B_WINDOW_RECREATE", "B_NURSE_TIME_BLOCK", "B_SURGEON_DAY_REPHASE", "B_OPTIONAL_PORTFOLIO"}
  };

  private int strategyIndex(NeighborhoodStrategy strategy) {
    return strategy == NeighborhoodStrategy.INTENSIFICATION ? 0 : 1;
  }

  private double[] ansProbabilities(NeighborhoodStrategy strategy) {
    int branch = strategyIndex(strategy);
    int size = branch == 0 ? A_OPERATORS : B_OPERATORS;
    double[] probabilities = new double[size];
    if (!adaptiveNeighborhoodEnabled) {
      double[] fixed=branch==0 ? new double[] {0.21,0.24,0.18,0.22,0.15}
          : new double[] {0.38,0.25,0.17,0.20};
      System.arraycopy(fixed,0,probabilities,0,size);
      return probabilities;
    }
    double sum = 0;
    for (int i = 0; i < size; i++)
      sum += ansScore[branch][i];
    for (int i = 0; i < size; i++)
      probabilities[i] = ANS_MIN_PROBABILITY
          + (1.0 - size * ANS_MIN_PROBABILITY) * ansScore[branch][i] / sum;
    return probabilities;
  }

  private int sampleAnsOperator(NeighborhoodStrategy strategy) {
    double[] probabilities = ansProbabilities(strategy);
    double r = rand.nextDouble();
    for (int i = 0; i < probabilities.length; i++) {
      r -= probabilities[i];
      if (r < 0) return i;
    }
    return probabilities.length - 1;
  }

  private Move buildAnsMove(NeighborhoodStrategy strategy, int operator,
      long deadline, boolean allowOptionalRemoval) {
    // The optional-portfolio operator explicitly manages removals and repairs;
    // all proposals still pass the exact full constraint evaluator.
    return buildMacroMove(strategy,operator,deadline);
  }

  private Move pickAdaptiveMove(NeighborhoodStrategy strategy, long deadline,
      boolean allowOptionalRemoval) {
    lastSelectedOperator = -1;
    if (P==0 || System.currentTimeMillis()>=deadline) return null;
    int branch=strategyIndex(strategy);
    int count=branch==0?A_OPERATORS:B_OPERATORS;
    boolean[] tried=new boolean[count];
    // Weighted WITHOUT replacement. Unavailable operators earn negative feedback;
    // otherwise an exhausted optional operator can dominate the probability table.
    for (int k=0;k<count && System.currentTimeMillis()<deadline;k++) {
      double[] probabilities=ansProbabilities(strategy);
      double sum=0;
      for (int i=0;i<count;i++) if (!tried[i]) sum+=probabilities[i];
      if (sum<=0) return null;
      double lottery=rand.nextDouble()*sum;
      int op=-1;
      for (int i=0;i<count;i++) if (!tried[i]) {
        lottery-=probabilities[i];
        if (lottery<=0) { op=i;break; }
      }
      if (op<0) for (int i=count-1;i>=0;i--) if (!tried[i]) {op=i;break;}
      tried[op]=true;
      Move move=buildAnsMove(strategy,op,deadline,allowOptionalRemoval);
      if (move!=null) { lastSelectedOperator=op;return move; }
      ansUnavailable[branch][op]++;
      if (adaptiveNeighborhoodEnabled) {
        ansScore[branch][op]=Math.max(ANS_MIN_SCORE,
            (1-ANS_LEARNING_RATE)*ansScore[branch][op]
                + ANS_LEARNING_RATE*ANS_MIN_SCORE);
      }
    }
    return null;
  }

  // Pure SA: one unified lottery over all nine macro operators (A1-A5, B1-B4).
  // Scores are shared in one sampling distribution, not a branch-first lottery.
  private NeighborhoodStrategy lastUnifiedStrategy = NeighborhoodStrategy.INTENSIFICATION;

  private Move pickUnifiedMacroMove(long deadline) {
    lastSelectedOperator = -1;
    if (P == 0 || System.currentTimeMillis() >= deadline) return null;
    final int count = A_OPERATORS + B_OPERATORS;
    boolean[] tried = new boolean[count];
    for (int attempt = 0; attempt < count && System.currentTimeMillis() < deadline; attempt++) {
      double totalScore = 0.0;
      for (int i = 0; i < count; i++) if (!tried[i]) {
        int branch = i < A_OPERATORS ? 0 : 1;
        int op = branch == 0 ? i : i - A_OPERATORS;
        totalScore += adaptiveNeighborhoodEnabled ?
            0.03 + 0.73 * ansScore[branch][op] : 1.0;
      }
      if (totalScore <= 0.0) return null;
      double lottery = rand.nextDouble() * totalScore;
      int chosen = -1;
      for (int i = 0; i < count; i++) if (!tried[i]) {
        int branch = i < A_OPERATORS ? 0 : 1;
        int op = branch == 0 ? i : i - A_OPERATORS;
        lottery -= adaptiveNeighborhoodEnabled ?
            0.03 + 0.73 * ansScore[branch][op] : 1.0;
        if (lottery <= 0.0) { chosen = i; break; }
      }
      if (chosen < 0) for (int i = count - 1; i >= 0; i--)
        if (!tried[i]) { chosen = i; break; }
      tried[chosen] = true;
      int branch = chosen < A_OPERATORS ? 0 : 1;
      int op = branch == 0 ? chosen : chosen - A_OPERATORS;
      NeighborhoodStrategy strategy = branch == 0
          ? NeighborhoodStrategy.INTENSIFICATION : NeighborhoodStrategy.DIVERSIFICATION;
      Move move = buildAnsMove(strategy, op, deadline, false);
      if (move != null) {
        lastSelectedOperator = op;
        lastUnifiedStrategy = strategy;
        return move;
      }
      ansUnavailable[branch][op]++;
      if (adaptiveNeighborhoodEnabled) ansScore[branch][op] = Math.max(
          ANS_MIN_SCORE, (1 - ANS_LEARNING_RATE) * ansScore[branch][op]
              + ANS_LEARNING_RATE * ANS_MIN_SCORE);
    }
    return null;
  }

  private SolutionState generateUnifiedSANeighbor(SolutionState incumbent, long deadline) {
    SolutionState candidate = incumbent.copy(R, D, N, S, input.Surgeons(), T);
    currentState = candidate;
    try {
      Move move = pickUnifiedMacroMove(deadline);
      if (move == null) return incumbent;
      int selectedOperator = lastSelectedOperator;
      NeighborhoodStrategy selectedStrategy = lastUnifiedStrategy;
      move.apply(candidate);
      evaluateFull(candidate);
      recordAnsOutcome(selectedStrategy, selectedOperator,
          candidate.hardViolations == 0, incumbent.softCost - candidate.softCost);
      return candidate.hardViolations == 0 ? candidate : incumbent;
    } finally {
      currentState = incumbent;
    }
  }

  private void recordAnsOutcome(NeighborhoodStrategy strategy, int operator,
      boolean feasible, double gain) {
    if (operator < 0) return;
    int branch = strategyIndex(strategy);
    ansAttempts[branch][operator]++;
    if (feasible) ansFeasible[branch][operator]++;
    if (feasible && gain > 0.0) {
      ansImprovements[branch][operator]++;
      ansTotalGain[branch][operator] += gain;
    }
    if (!adaptiveNeighborhoodEnabled) return;
    // A bounded, scale-independent reward makes the policy robust across instances.
    // Non-improving/invalid moves receive 0; successes earn up to 1.
    double reward = feasible && gain > 0.0
        ? gain / (gain + ANS_REWARD_SCALE) : 0.0;
    double old = ansScore[branch][operator];
    // Keep scores strictly positive; prevents permanent starvation.
    double updated = (1.0 - ANS_LEARNING_RATE) * old
        + ANS_LEARNING_RATE * (ANS_MIN_SCORE + reward);
    ansScore[branch][operator] = Math.max(ANS_MIN_SCORE,
        Math.min(ANS_MAX_SCORE, updated));
  }

  /** Enable or disable adaptive neighborhood selection. */
  public void setAdaptiveNeighborhoodEnabled(boolean enabled) {
    this.adaptiveNeighborhoodEnabled = enabled;
  }

  public void printAdaptiveNeighborhoodReport() {
    for (int branch = 0; branch < 2; branch++) {
      NeighborhoodStrategy strategy = branch == 0
          ? NeighborhoodStrategy.INTENSIFICATION : NeighborhoodStrategy.DIVERSIFICATION;
      double[] p = ansProbabilities(strategy);
      System.out.println("[Adaptive Neighborhood Selection (ANS)] " + strategy + " adaptive=" + adaptiveNeighborhoodEnabled);
      for (int i = 0; i < p.length; i++) {
        System.out.printf(java.util.Locale.US,
            "  %-26s p=%.4f attempts=%d unavailable=%d feasible=%d improved=%d totalGain=%.2f%n",
            ANS_OPERATOR_NAMES[branch][i], p[i], ansAttempts[branch][i],
            ansUnavailable[branch][i], ansFeasible[branch][i],
            ansImprovements[branch][i], ansTotalGain[branch][i]);
      }
    }
  }

  private String ansProbabilityCsv() {
    double[] a = ansProbabilities(NeighborhoodStrategy.INTENSIFICATION);
    double[] b = ansProbabilities(NeighborhoodStrategy.DIVERSIFICATION);
    return "," + a[0] + "," + a[1] + "," + a[2] + "," + a[3] + "," + a[4]
        + "," + b[0] + "," + b[1] + "," + b[2] + "," + b[3];
  }

  // Probability of explicitly exploring an unscheduled optional patient.
  // The old implementation only hit a useful day-room-OT combination by chance.
  // Counts candidate evaluations, including repeated placements across calls.
  // Included in the existing optimization deadline; this adds no extra runtime.
  private double initialSoftCost;
  private int initialHardViolations;
  private long actualRuntimeMillis;
  private int completedIterations;

  private void loadSolution(String solutionFile) throws IOException {
    this.currentState = new SolutionState(R, D, N, S, input.Surgeons(), T);
    JSONObject j_sol = new JSONObject(new JSONTokener(new FileReader(solutionFile)));

    // 1. Initialize Patients from Input (ensure index i == pIndex)
    for (int i = 0; i < P; i++) {
      OutputPatient op = new OutputPatient();
      op.id = input.PatientId(i); // Assuming PatientId(i) exists
      op.pIndex = i;
      op.assignedDay = null; // Default unassigned
      op.assignedRoom = null;
      op.assignedTheater = null;
      currentState.patients.add(op);
    }

    // 2. Update with JSON Data
    JSONArray j_pats = j_sol.getJSONArray("patients");
    for (int i = 0; i < j_pats.length(); i++) {
      JSONObject jp = j_pats.getJSONObject(i);
      String id = jp.getString("id");
      int pIndex = input.findPatientIndex(id);

      if (pIndex != -1 && pIndex < P) {
        OutputPatient op = currentState.patients.get(pIndex);
        if (jp.has("admission_day") && !jp.get("admission_day").toString().equals("none")) {
          op.assignedDay = jp.getInt("admission_day");
          op.assignedRoom = jp.getString("room");
          op.assignedTheater = jp.getString("operating_theater");
          op.rIndex = input.findRoomIndex(op.assignedRoom);
          op.tIndex = input.findOperatingTheaterIndex(op.assignedTheater);
        }
      }
    }
    // No need to sort, already indexed by pIndex

    // Parse Nurses
    JSONArray j_nurs = j_sol.getJSONArray("nurses");
    for (int i = 0; i < j_nurs.length(); i++) {
      JSONObject jn = j_nurs.getJSONObject(i);
      OutputNurse on = new OutputNurse();
      on.id = jn.getString("id");
      on.nIndex = input.findNurseIndex(on.id);
      JSONArray assigns = jn.getJSONArray("assignments");
      for (int k = 0; k < assigns.length(); k++) {
        JSONObject ja = assigns.getJSONObject(k);
        int day = ja.getInt("day");
        String shiftStr = ja.getString("shift");
        int shiftIdx = input.findShiftIndex(shiftStr); // 0,1,2
        int globalShift = day * input.ShiftsPerDay() + shiftIdx;

        JSONArray rooms = ja.getJSONArray("rooms");
        List<String> rList = new ArrayList<>();
        for (int r = 0; r < rooms.length(); r++)
          rList.add(rooms.getString(r));

        on.assignments.put(globalShift, rList);
      }
      currentState.nurses.add(on);
    }
    currentState.nurses.sort((a, b) -> Integer.compare(a.nIndex, b.nIndex));
  }

  private void rebuildHelpers(SolutionState state) {
    // Clear helpers handled in constructor, just populate them
    // 1. Room Occupancy
    for (OutputPatient p : state.patients) {
      if (p.assignedDay == null)
        continue;
      int len = input.PatientLengthOfStay(p.pIndex);
      for (int d = p.assignedDay; d < Math.min(D, p.assignedDay + len); d++) {
        state.roomDayOccupancy[p.rIndex][d].add(p.pIndex);
      }
    }
    // Occupants (fixed)
    for (int occ = 0; occ < input.Occupants(); occ++) {
      int r = input.OccupantRoom(occ);
      int len = input.OccupantLengthOfStay(occ);
      for (int d = 0; d < Math.min(D, len); d++) {
        // We use negative index or separate list?
        // Let's use Patients + occ index for ID
        state.roomDayOccupancy[r][d].add(P + occ);
      }
    }

    // 2. Nurse Assignments
    for (OutputNurse n : state.nurses) {
      for (Map.Entry<Integer, List<String>> entry : n.assignments.entrySet()) {
        int s = entry.getKey();
        for (String roomId : entry.getValue()) {
          int r = input.findRoomIndex(roomId);
          state.roomShiftNurse[r][s] = n.nIndex;
        }
      }
    }

    // 4. Surgeon & OT Loads - Populate from Patients
    // Reset first? New State has 0s.
    for (OutputPatient p : state.patients) {
      if (p.assignedDay == null)
        continue;
      // Surgeon
      int surg = input.PatientSurgeon(p.pIndex);
      state.surgeonDayLoad[surg][p.assignedDay] += input.PatientSurgeryDuration(p.pIndex);
      // OT
      state.operatingTheaterDayLoad[p.tIndex][p.assignedDay] += input.PatientSurgeryDuration(p.pIndex);
    }
  }

  // --- Evaluation ---

  // Calculates Full Cost from scratch and updates state.softCost /
  // state.hardViolations
  public void evaluateFull(SolutionState state) {
    evaluateFull(state, null);
  }

  // Optional breakdown uses exactly the same expressions as the objective.
  private void evaluateFull(SolutionState state, SoftConstraintBreakdown breakdown) {
    double cost = 0;
    int hard = 0;

    // Reset Loads
    for (int n = 0; n < N; n++)
      Arrays.fill(state.nurseShiftLoad[n], 0);
    for (int s = 0; s < input.Surgeons(); s++)
      Arrays.fill(state.surgeonDayLoad[s], 0);
    for (int t = 0; t < T; t++)
      Arrays.fill(state.operatingTheaterDayLoad[t], 0);

    // Populate Surgeon & OT Loads from Patients
    for (OutputPatient p : state.patients) {
      if (p.assignedDay == null)
        continue;
      int surg = input.PatientSurgeon(p.pIndex);
      state.surgeonDayLoad[surg][p.assignedDay] += input.PatientSurgeryDuration(p.pIndex);
      state.operatingTheaterDayLoad[p.tIndex][p.assignedDay] += input.PatientSurgeryDuration(p.pIndex);
    }

    // --- S1: Room Mixed Age (Hard & Soft Logic combined per room/day) ---
    // Also check H1: Room Gender Mix
    for (int r = 0; r < R; r++) {
      for (int d = 0; d < D; d++) {
        List<Integer> occupants = state.roomDayOccupancy[r][d];
        if (occupants.isEmpty())
          continue;

        int minAge = Integer.MAX_VALUE, maxAge = Integer.MIN_VALUE;
        int countA = 0, countB = 0;

        for (int idx : occupants) {
          // Age
          int age = (idx < P) ? input.PatientAgeGroup(idx) : input.OccupantAgeGroup(idx - P);
          minAge = Math.min(minAge, age);
          maxAge = Math.max(maxAge, age);

          // Gender H1
          IHTP_Input.Gender gender = (idx < P) ? input.PatientGender(idx) : input.OccupantGender(idx - P);
          if (gender == IHTP_Input.Gender.A)
            countA++;
          else if (gender == IHTP_Input.Gender.B)
            countB++;
        }

        // S1
        if (maxAge > minAge)
          { cost += (maxAge - minAge) * w_age;
          if (breakdown != null) breakdown.roomAgeMix += (maxAge - minAge) * w_age; }

        // H1
        if (countA > 0 && countB > 0)
          hard++;

        // H7: Room Capacity
        if (occupants.size() > input.RoomCapacity(r))
          hard++;
      }
    }

    // --- Calculate Nurse Loads & S2, S3, S4 ---
    // Need to iterate per room/shift to see which nurse handles it
    for (int r = 0; r < R; r++) {
      for (int s = 0; s < S; s++) {
        int day = s / input.ShiftsPerDay();
        List<Integer> occupants = state.roomDayOccupancy[r][day];

        int nIdx = state.roomShiftNurse[r][s];
        if (nIdx == -1) {
          // H9: Uncovered Room
          if (!occupants.isEmpty())
            hard++;
          continue;
        }

        for (int idx : occupants) {
          int workload = 0;
          int skillReq = 0;

          if (idx < P) {
            // Patient
            if (state.patients.get(idx).assignedDay == null)
              continue; // Safety check
            int admissionDay = state.patients.get(idx).assignedDay;
            int relShift = s - admissionDay * input.ShiftsPerDay();
            if (relShift >= 0 && relShift < input.PatientLengthOfStay(idx) * input.ShiftsPerDay()) {
              workload = input.PatientWorkloadProduced(idx, relShift);
              skillReq = input.PatientSkillLevelRequired(idx, relShift);
            }
          } else {
            // Occupant
            int occ = idx - P;
            workload = input.OccupantWorkloadProduced(occ, s);
            skillReq = input.OccupantSkillLevelRequired(occ, s);
          }

          state.nurseShiftLoad[nIdx][s] += workload;

          // S2: Nurse Skill
          int nSkill = input.NurseSkillLevel(nIdx);
          if (skillReq > nSkill) {
            { cost += (skillReq - nSkill) * w_skill;
          if (breakdown != null) breakdown.roomSkillLevel += (skillReq - nSkill) * w_skill; }
          }
        }
      }
    }

    // S4: Nurse Excessive Workload (after summing up)
    // S4 & H8: Nurse Excessive Workload & Presence
    for (OutputNurse n : state.nurses) {
      // H8 Check: Assigned shifts must be working shifts
      for (int s : n.assignments.keySet()) {
        if (!n.assignments.get(s).isEmpty()) {
          if (!input.IsNurseWorkingInShift(n.nIndex, s))
            hard++;
        }
      }
    }

    for (int n = 0; n < N; n++) {
      for (int s = 0; s < S; s++) {
        int maxLoad = input.NurseMaxLoad(n, s);
        if (state.nurseShiftLoad[n][s] > maxLoad) {
          { cost += (state.nurseShiftLoad[n][s] - maxLoad) * w_load;
          if (breakdown != null) breakdown.excessiveNurseWorkload += (state.nurseShiftLoad[n][s] - maxLoad) * w_load; }
        }
      }
    }

    // S3: Continuity of Care (Distinct nurses per patient)
    for (int p = 0; p < P; p++) {
      OutputPatient op = state.patients.get(p);
      if (op.assignedDay == null)
        continue;

      // Count distinct nurses
      boolean[] seen = new boolean[N];
      int distinct = 0;

      int len = input.PatientLengthOfStay(p);
      int startS = op.assignedDay * input.ShiftsPerDay();
      int endS = (op.assignedDay + len) * input.ShiftsPerDay();

      for (int s = startS; s < endS; s++) {
        if (s >= S)
          break;
        int nIdx = state.roomShiftNurse[op.rIndex][s];
        if (nIdx != -1 && !seen[nIdx]) {
          seen[nIdx] = true;
          distinct++;
        }
      }
      if (distinct > 0)
        { cost += distinct * w_cont;
          if (breakdown != null) breakdown.continuityOfCare += distinct * w_cont; }
    }
    // Occupants Continuity
    for (int occ = 0; occ < input.Occupants(); occ++) {
      int r = input.OccupantRoom(occ);
      int len = input.OccupantLengthOfStay(occ);
      boolean[] seen = new boolean[N];
      int distinct = 0;
      for (int s = 0; s < len * input.ShiftsPerDay(); s++) {
        // Ensure s < S
        if (s >= S)
          break;
        int nIdx = state.roomShiftNurse[r][s];
        if (nIdx != -1 && !seen[nIdx]) {
          seen[nIdx] = true;
          distinct++;
        }
      }
      if (distinct > 0)
        { cost += distinct * w_cont;
          if (breakdown != null) breakdown.continuityOfCare += distinct * w_cont; }
    }

    // S5: Open Operating Theater
    int[] theaterUsedDays = new int[T * D]; // Flat map [t*D + d] -> count
    for (OutputPatient p : state.patients) {
      if (p.assignedDay == null)
        continue;
      theaterUsedDays[p.tIndex * D + p.assignedDay]++;
    }
    for (int i = 0; i < theaterUsedDays.length; i++) {
      if (theaterUsedDays[i] > 0)
        { cost += w_ot;
          if (breakdown != null) breakdown.openOperatingTheater += w_ot; }
    }

    // S6: Surgeon Transfer (Distinct theaters per day)
    for (int surg = 0; surg < input.Surgeons(); surg++) {
      for (int d = 0; d < D; d++) {
        boolean[] tUsed = new boolean[T];
        int tCount = 0;
        for (OutputPatient p : state.patients) {
          if (p.assignedDay != null && p.assignedDay == d && input.PatientSurgeon(p.pIndex) == surg) {
            if (!tUsed[p.tIndex]) {
              tUsed[p.tIndex] = true;
              tCount++;
            }
          }
        }
        if (tCount > 1)
          { cost += (tCount - 1) * w_trans;
          if (breakdown != null) breakdown.surgeonTransfer += (tCount - 1) * w_trans; }
      }
    }

    // S7: Admission Delay
    for (OutputPatient p : state.patients) {
      if (p.assignedDay != null) {
        int release = input.PatientSurgeryReleaseDay(p.pIndex);
        if (p.assignedDay > release) {
          { cost += (p.assignedDay - release) * w_delay;
          if (breakdown != null) breakdown.patientDelay += (p.assignedDay - release) * w_delay; }
        }
      }
    }

    // S8: Unscheduled Optional
    for (OutputPatient p : state.patients) {
      if (p.assignedDay == null) {
        if (!input.PatientMandatory(p.pIndex))
          { cost += w_opt;
          if (breakdown != null) breakdown.unscheduledOptional += w_opt; }
        else
          hard++; // H5 Mandatory unscheduled
      }
    }

    // H2: Patient-Room Compatibility (Incremental check during room loop or here)
    for (int r = 0; r < R; r++) {
      for (int d = 0; d < D; d++) {
        for (int pid : state.roomDayOccupancy[r][d]) {
          if (pid < P) { // Patient
            if (input.IncompatibleRoom(pid, r))
              hard++;
          }
        }
      }
    }

    // H3: Surgeon Overtime
    for (int s = 0; s < input.Surgeons(); s++) {
      for (int d = 0; d < D; d++) {
        if (state.surgeonDayLoad[s][d] > input.SurgeonMaxSurgeryTime(s, d)) {
          hard++;
          // Could punish proportional to violations
        }
      }
    }

    // H4: OT Overtime
    for (int t = 0; t < T; t++) {
      for (int d = 0; d < D; d++) {
        if (state.operatingTheaterDayLoad[t][d] > input.OperatingTheaterAvailability(t, d)) {
          hard++;
        }
      }
    }

    // H6: Admission Day (inside existing S7 loop or separate)
    // S7 loop at 430 checks delay. Let's add H6 there or separately.
    for (OutputPatient p : state.patients) {
      if (p.assignedDay != null) {
        int release = input.PatientSurgeryReleaseDay(p.pIndex);
        int due = input.PatientLastPossibleDay(p.pIndex);
        if (p.assignedDay < release || p.assignedDay > due) {
          hard++;
        }
      }
    }

    state.softCost = cost;
    state.hardViolations = hard;
  }

  // --- Moves ---

  // --- Moves Definitions ---

  abstract class Move {
    abstract void apply(SolutionState state);

    abstract void undo(SolutionState state);

    // Basic feasibility check (e.g. bounds), specialized checks done in loop via
    // evaluateFull
    boolean isFeasible(SolutionState state) {
      return true;
    }
  }

  // 1. Atomic: Set Patient
  class MoveSetPatient extends Move {
    OutputPatient p;
    int oldDay, newDay;
    String oldRoom, newRoom;
    String oldT, newT;
    // Cache
    int pid, newRIdx, newTIdx;
    int oldRIdx, oldTIdx;

    public MoveSetPatient(OutputPatient p, int d, String r, String t) {
      this.p = p;
      this.newDay = d;
      this.newRoom = r;
      this.newT = t;
      this.oldDay = (p.assignedDay == null) ? -1 : p.assignedDay;
      this.oldRoom = p.assignedRoom;
      this.oldT = p.assignedTheater;
      this.pid = p.pIndex;
      this.newRIdx = input.findRoomIndex(r);
      this.newTIdx = input.findOperatingTheaterIndex(t);
      this.oldRIdx = (oldRoom != null) ? input.findRoomIndex(oldRoom) : -1;
      this.oldTIdx = (oldT != null) ? input.findOperatingTheaterIndex(oldT) : -1;
    }

    void apply(SolutionState state) {
      // Remove old
      if (oldDay != -1) {
        int len = input.PatientLengthOfStay(pid);
        for (int k = 0; k < len; k++) {
          int day = oldDay + k;
          if (day < D)
            state.roomDayOccupancy[oldRIdx][day].remove((Integer) pid);
        }
      }
      // Add new
      p.assignedDay = newDay;
      p.assignedRoom = newRoom;
      p.assignedTheater = newT;
      p.rIndex = newRIdx;
      p.tIndex = newTIdx;

      int len = input.PatientLengthOfStay(pid);
      for (int k = 0; k < len; k++) {
        int day = newDay + k;
        if (day < D)
          state.roomDayOccupancy[newRIdx][day].add(pid);
      }
    }

    void undo(SolutionState state) {
      // Remove new
      int len = input.PatientLengthOfStay(pid);
      for (int k = 0; k < len; k++) {
        int day = newDay + k;
        if (day < D)
          state.roomDayOccupancy[newRIdx][day].remove((Integer) pid);
      }
      // Restore old
      if (oldDay != -1) {
        p.assignedDay = oldDay;
        p.assignedRoom = oldRoom;
        p.assignedTheater = oldT;
        p.rIndex = oldRIdx;
        p.tIndex = oldTIdx;

        for (int k = 0; k < len; k++) {
          int day = oldDay + k;
          if (day < D)
            state.roomDayOccupancy[oldRIdx][day].add(pid);
        }
      } else {
        p.assignedDay = null;
        p.assignedRoom = null;
        p.assignedTheater = null;
        p.rIndex = -1;
        p.tIndex = -1;
      }
    }
  }

  // 2. Atomic: Remove Patient
  class MoveRemovePatient extends Move {
    OutputPatient p;
    int oldDay;
    String oldRoom, oldT;
    int oldRIdx, oldTIdx;

    public MoveRemovePatient(OutputPatient p) {
      this.p = p;
      this.oldDay = (p.assignedDay != null) ? p.assignedDay : -1;
      this.oldRoom = p.assignedRoom;
      this.oldT = p.assignedTheater;
      this.oldRIdx = (oldRoom != null) ? input.findRoomIndex(oldRoom) : -1;
      this.oldTIdx = (oldT != null) ? input.findOperatingTheaterIndex(oldT) : -1;
    }

    void apply(SolutionState state) {
      if (oldDay == -1)
        return; // already removed
      int len = input.PatientLengthOfStay(p.pIndex);
      for (int k = 0; k < len; k++) {
        int d = oldDay + k;
        if (d < D)
          state.roomDayOccupancy[oldRIdx][d].remove((Integer) p.pIndex);
      }
      p.assignedDay = null;
      p.assignedRoom = null;
      p.assignedTheater = null;
      p.rIndex = -1;
      p.tIndex = -1;
    }

    void undo(SolutionState state) {
      if (oldDay == -1)
        return;
      p.assignedDay = oldDay;
      p.assignedRoom = oldRoom;
      p.assignedTheater = oldT;
      p.rIndex = oldRIdx;
      p.tIndex = oldTIdx;
      // Restore occupancy
      int len = input.PatientLengthOfStay(p.pIndex);
      for (int k = 0; k < len; k++) {
        int d = oldDay + k;
        if (d < D)
          state.roomDayOccupancy[oldRIdx][d].add(p.pIndex);
      }
    }
  }

  // --- Simulated Annealing ---
  /**
   * Pure Simulated Annealing. The initial PA-ILS solution must already be feasible. Every
   * neighborhood candidate is evaluated before it can replace the incumbent,
   * therefore a hard violation can never enter currentState or bestState.
   */
  public void runSimulatedAnnealing() {
    for (int branch = 0; branch < 2; branch++) {
      Arrays.fill(ansScore[branch], 1.0);
      Arrays.fill(ansAttempts[branch], 0L);
      Arrays.fill(ansUnavailable[branch], 0L);
      Arrays.fill(ansFeasible[branch], 0L);
      Arrays.fill(ansImprovements[branch], 0L);
      Arrays.fill(ansTotalGain[branch], 0.0);
    }

    evaluateFull(currentState);
    initialSoftCost = currentState.softCost;
    initialHardViolations = currentState.hardViolations;
    if (currentState.hardViolations != 0) {
      throw new IllegalStateException(
          "Pure Simulated Annealing requires a feasible PA-ILS solution; hard violations = "
              + currentState.hardViolations);
    }

    bestState = currentState.copy(R, D, N, S, input.Surgeons(), T);
    double temperature = initialTemperature;
    long start = System.currentTimeMillis();
    long deadline = start + timeLimitSeconds * 1000L;
    long nextReheatingTime = reheatingEnabled
        ? start + reheatingIntervalMillis : Long.MAX_VALUE;
    int reheatingCount = 0;
    int iteration = 0;
    int acceptedCount = 0;
    int stagnation = 0;

    try (java.io.BufferedWriter log = logFilePath == null ? null
        : new java.io.BufferedWriter(new java.io.FileWriter(logFilePath))) {
      if (log != null) {
        log.write("iteration,time_ms,current_hard,best_hard,current_soft,best_soft,"
            + "delta,temperature,accepted,accepted_count,acceptance_rate,stagnation,"
            + "current_optional_scheduled,best_optional_scheduled,reason,selected_strategy,"
            + "ans_a_theater,ans_a_nurse_rebuild,ans_a_room_cohort,ans_a_optional_pair,"
            + "ans_a_surgeon_pull,ans_b_window_recreate,ans_b_nurse_block,"
            + "ans_b_day_transpose,ans_b_optional_portfolio\n");
        log.write("0," + (System.currentTimeMillis() - start) + ","
            + currentState.hardViolations + "," + bestState.hardViolations + ","
            + currentState.softCost + "," + bestState.softCost + ",0.0,"
            + temperature + ",true,0,0.0,0,"
            + countScheduledOptional(currentState) + ","
            + countScheduledOptional(bestState) + ",INIT,INIT"
            + ansProbabilityCsv() + "\n");
        log.flush();
      }

      while (System.currentTimeMillis() < deadline) {
        long now = System.currentTimeMillis();
        if (reheatingEnabled && now >= nextReheatingTime) {
          temperature = initialTemperature;
          reheatingCount++;
          System.out.printf(java.util.Locale.US,
              "[SA REHEATING] count=%d elapsed=%.2fs temperature=%.4f "
                  + "current_soft=%.2f best_soft=%.2f%n",
              reheatingCount, (now - start) / 1000.0, temperature,
              currentState.softCost, bestState.softCost);
          do {
            nextReheatingTime += reheatingIntervalMillis;
          } while (nextReheatingTime <= now);
        }

        iteration++;
        SolutionState incumbent = currentState;
        SolutionState candidate = generateUnifiedSANeighbor(incumbent, deadline);
        double delta = candidate.softCost - incumbent.softCost;
        boolean accepted = delta <= 0.0
            || (temperature > 0.0 && rand.nextDouble() < Math.exp(-delta / temperature));
        String reason = delta < 0.0 ? "IMPROVEMENT"
            : delta == 0.0 ? "EQUAL" : accepted ? "SA" : "REJECT";

        currentState = accepted ? candidate : incumbent;
        if (accepted) acceptedCount++;
        if (currentState.hardViolations != 0)
          throw new IllegalStateException("Internal feasibility guard failed");

        if (currentState.softCost < bestState.softCost) {
          bestState = currentState.copy(R, D, N, S, input.Surgeons(), T);
          saveBest(bestState);
          stagnation = 0;
        } else {
          stagnation++;
        }

        temperature = Math.max(finalTemperature, temperature * coolingRate);

        if (iteration % 10000 == 0) {
          System.out.printf(java.util.Locale.US,
              "[SA PROGRESS] iteration=%d | elapsed=%.2fs | current_soft=%.2f "
                  + "| best_soft=%.2f | stagnation=%d%n",
              iteration, (System.currentTimeMillis() - start) / 1000.0,
              currentState.softCost, bestState.softCost, stagnation);
        }

        if (log != null) {
          double acceptanceRate = acceptedCount / (double) iteration;
          log.write(iteration + "," + (System.currentTimeMillis() - start) + ","
              + currentState.hardViolations + "," + bestState.hardViolations + ","
              + currentState.softCost + "," + bestState.softCost + "," + delta + ","
              + temperature + "," + accepted + "," + acceptedCount + ","
              + acceptanceRate + "," + stagnation + ","
              + countScheduledOptional(currentState) + ","
              + countScheduledOptional(bestState) + "," + reason + ","
              + lastUnifiedStrategy + ansProbabilityCsv() + "\n");
          if (iteration % 100 == 0) log.flush();
        }
      }
    } catch (IOException e) {
      throw new RuntimeException("Cannot write optimization log", e);
    }

    currentState = bestState.copy(R, D, N, S, input.Surgeons(), T);
    completedIterations = iteration;
    actualRuntimeMillis = System.currentTimeMillis() - start;
    saveBest(bestState);
    System.out.println("Pure Simulated Annealing finished: iterations=" + iteration
        + ", best soft cost=" + bestState.softCost
        + ", hard violations=" + bestState.hardViolations
        + ", scheduled optional=" + countScheduledOptional(bestState));
    System.out.println("[SA REHEATING SUMMARY] enabled=" + reheatingEnabled
        + ", interval_seconds=" + (reheatingIntervalMillis / 1000L)
        + ", reheating_count=" + reheatingCount);
    printAdaptiveNeighborhoodReport();
  }

  public double getInitialSoftCost() {
    return initialSoftCost;
  }

  public int getInitialHardViolations() {
    return initialHardViolations;
  }

  public double getBestSoftCost() {
    return bestState == null ? Double.NaN : bestState.softCost;
  }

  public int getBestHardViolations() {
    return bestState == null ? Integer.MAX_VALUE : bestState.hardViolations;
  }

  public long getActualRuntimeMillis() {
    return actualRuntimeMillis;
  }

  public int getCompletedIterations() {
    return completedIterations;
  }

  public void setSeed(long seed) {
    this.rand = new Random(seed);
  }

  public void setTimeLimitSeconds(int seconds) {
    if (seconds <= 0)
      throw new IllegalArgumentException("Time limit must be greater than zero");
    this.timeLimitSeconds = seconds;
  }

  public void setLogFilePath(String path) {
    this.logFilePath = path;
  }

  /** Number of optional patients that are currently scheduled. */
  private int countScheduledOptional(SolutionState state) {
    int count = 0;
    for (OutputPatient p : state.patients) {
      if (!input.PatientMandatory(p.pIndex) && p.assignedDay != null)
        count++;
    }
    return count;
  }

  private boolean isFeasibleOptionalPlacement(SolutionState state, OutputPatient p,
      int day, int rIdx, int tIdx) {
    if (p.assignedDay != null || input.PatientMandatory(p.pIndex))
      return false;
    return isFeasiblePatientPlacement(state, p, day, rIdx, tIdx);
  }

  // Also supports temporarily detached mandatory patients during relocation.
  private boolean isFeasiblePatientPlacement(SolutionState state, OutputPatient p,
      int day, int rIdx, int tIdx) {
    if (p.assignedDay != null) return false;
    if (day < input.PatientSurgeryReleaseDay(p.pIndex)
        || day > input.PatientLastPossibleDay(p.pIndex)
        || day < 0 || day >= D || rIdx < 0 || rIdx >= R || tIdx < 0 || tIdx >= T)
      return false;
    if (day+input.PatientLengthOfStay(p.pIndex)>D
        || input.IncompatibleRoom(p.pIndex, rIdx))
      return false;

    int duration = input.PatientSurgeryDuration(p.pIndex);
    int surgeon = input.PatientSurgeon(p.pIndex);
    if (state.surgeonDayLoad[surgeon][day] + duration
        > input.SurgeonMaxSurgeryTime(surgeon, day))
      return false;
    if (state.operatingTheaterDayLoad[tIdx][day] + duration
        > input.OperatingTheaterAvailability(tIdx, day))
      return false;

    IHTP_Input.Gender patientGender = input.PatientGender(p.pIndex);
    int stay = input.PatientLengthOfStay(p.pIndex);
    for (int d = day; d < Math.min(D, day + stay); d++) {
      List<Integer> occupants = state.roomDayOccupancy[rIdx][d];
      if (occupants.size() >= input.RoomCapacity(rIdx))
        return false;

      for (int idx : occupants) {
        IHTP_Input.Gender existingGender = idx < P
            ? input.PatientGender(idx)
            : input.OccupantGender(idx - P);
        if (existingGender != patientGender)
          return false;
      }

      // Inserting a patient must not create an occupied but uncovered room.
      int firstShift = d * input.ShiftsPerDay();
      for (int k = 0; k < input.ShiftsPerDay(); k++) {
        if (state.roomShiftNurse[rIdx][firstShift + k] == -1)
          return false;
      }
    }
    return true;
  }

  private void saveBest(SolutionState state) {
    try {
      JSONObject root = new JSONObject();
      // 1. Patients
      JSONArray pats = new JSONArray();
      // Sort by ID to be deterministic
      List<OutputPatient> sortedP = new ArrayList<>(state.patients);
      sortedP.sort((a, b) -> a.id.compareTo(b.id)); // or pIndex

      for (OutputPatient op : sortedP) {
        JSONObject p = new JSONObject();
        p.put("id", op.id);
        if (op.assignedDay != null) {
          p.put("admission_day", op.assignedDay);
          p.put("room", op.assignedRoom);
          p.put("operating_theater", op.assignedTheater);
        } else {
          p.put("admission_day", "none");
        }
        pats.put(p);
      }
      root.put("patients", pats);

      // 2. Nurses
      JSONArray nurs = new JSONArray();
      List<OutputNurse> sortedN = new ArrayList<>(state.nurses);
      sortedN.sort((a, b) -> a.id.compareTo(b.id));

      for (OutputNurse on : sortedN) {
        JSONObject n = new JSONObject();
        n.put("id", on.id);
        JSONArray assigns = new JSONArray();

        // assignments map: shift -> list rooms
        // Need to sort assignments by day/shift
        List<Integer> shifts = new ArrayList<>(on.assignments.keySet());
        Collections.sort(shifts);

        for (int s : shifts) {
          List<String> rooms = on.assignments.get(s);
          if (rooms.isEmpty())
            continue;

          JSONObject a = new JSONObject();
          int d = s / input.ShiftsPerDay();
          int sh = s % input.ShiftsPerDay();
          a.put("day", d);
          a.put("shift", input.ShiftName(sh));

          JSONArray rArr = new JSONArray();
          for (String rm : rooms)
            rArr.put(rm);
          a.put("rooms", rArr);

          assigns.put(a);
        }
        n.put("assignments", assigns);
        nurs.put(n);
      }
      root.put("nurses", nurs);

      try (FileWriter fw = new FileWriter(this.outputFilePath)) {
        fw.write(root.toString(4));
      }

    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  // 3. Chain: Swap Patients
  class MoveSwapPatients extends Move {
    OutputPatient p1, p2;
    // p1 old data
    Integer d1;
    String r1, t1;
    // p2 old data
    Integer d2;
    String r2, t2;

    public MoveSwapPatients(OutputPatient p1, OutputPatient p2) {
      this.p1 = p1;
      this.p2 = p2;
      this.d1 = p1.assignedDay;
      this.r1 = p1.assignedRoom;
      this.t1 = p1.assignedTheater;
      this.d2 = p2.assignedDay;
      this.r2 = p2.assignedRoom;
      this.t2 = p2.assignedTheater;
    }

    void apply(SolutionState state) {
      // Remove both from old spots
      removeFromOccupancy(state, p1, d1, r1);
      removeFromOccupancy(state, p2, d2, r2);

      // Swap assignments
      p1.assignedDay = d2;
      p1.assignedRoom = r2;
      p1.assignedTheater = t2;
      p1.rIndex = (r2 != null) ? input.findRoomIndex(r2) : -1;
      p1.tIndex = (t2 != null) ? input.findOperatingTheaterIndex(t2) : -1;

      p2.assignedDay = d1;
      p2.assignedRoom = r1;
      p2.assignedTheater = t1;
      p2.rIndex = (r1 != null) ? input.findRoomIndex(r1) : -1;
      p2.tIndex = (t1 != null) ? input.findOperatingTheaterIndex(t1) : -1;

      // Add to new spots
      addToOccupancy(state, p1, d2, r2);
      addToOccupancy(state, p2, d1, r1);
    }

    void undo(SolutionState state) {
      // Remove from swapped spots
      removeFromOccupancy(state, p1, d2, r2);
      removeFromOccupancy(state, p2, d1, r1);

      // Restore
      p1.assignedDay = d1;
      p1.assignedRoom = r1;
      p1.assignedTheater = t1;
      p1.rIndex = (r1 != null) ? input.findRoomIndex(r1) : -1;
      p1.tIndex = (t1 != null) ? input.findOperatingTheaterIndex(t1) : -1;

      p2.assignedDay = d2;
      p2.assignedRoom = r2;
      p2.assignedTheater = t2;
      p2.rIndex = (r2 != null) ? input.findRoomIndex(r2) : -1;
      p2.tIndex = (t2 != null) ? input.findOperatingTheaterIndex(t2) : -1;

      addToOccupancy(state, p1, d1, r1);
      addToOccupancy(state, p2, d2, r2);
    }

    private void removeFromOccupancy(SolutionState s, OutputPatient p, Integer d, String r) {
      if (d == null || r == null)
        return;
      int rIdx = input.findRoomIndex(r);
      int len = input.PatientLengthOfStay(p.pIndex);
      for (int k = 0; k < len; k++) {
        int dx = d + k;
        if (dx < D)
          s.roomDayOccupancy[rIdx][dx].remove((Integer) p.pIndex);
      }
    }

    private void addToOccupancy(SolutionState s, OutputPatient p, Integer d, String r) {
      if (d == null || r == null)
        return;
      int rIdx = input.findRoomIndex(r);
      int len = input.PatientLengthOfStay(p.pIndex);
      for (int k = 0; k < len; k++) {
        int dx = d + k;
        if (dx < D)
          s.roomDayOccupancy[rIdx][dx].add(p.pIndex);
      }
    }

    boolean isFeasible(SolutionState state) {
      // Basic hard constraint checks could be here
      // e.g. Incompatible Room?
      if (p1.assignedRoom != null && input.IncompatibleRoom(p1.pIndex, p1.rIndex))
        return false;
      if (p2.assignedRoom != null && input.IncompatibleRoom(p2.pIndex, p2.rIndex))
        return false;
      return true;
    }
  }

  // 4. Nurse Move: Swap Room
  class MoveSwapNurseRoomsSingle extends Move {
    OutputNurse n1, n2;
    int shift;
    String r1, r2; // Room IDs to swap. If one is null, it's a Give.

    public MoveSwapNurseRoomsSingle(OutputNurse n1, OutputNurse n2, int s, String room1, String room2) {
      this.n1 = n1;
      this.n2 = n2;
      this.shift = s;
      this.r1 = room1;
      this.r2 = room2;
    }

    void apply(SolutionState s) {
      // Apply to Maps in OutputNurse & state.roomShiftNurse
      List<String> list1 = n1.assignments.computeIfAbsent(shift, k -> new ArrayList<>());
      List<String> list2 = n2.assignments.computeIfAbsent(shift, k -> new ArrayList<>());

      if (r1 != null) {
        list1.remove(r1);
        list2.add(r1);
        s.roomShiftNurse[input.findRoomIndex(r1)][shift] = n2.nIndex;
      }
      if (r2 != null) {
        list2.remove(r2);
        list1.add(r2);
        s.roomShiftNurse[input.findRoomIndex(r2)][shift] = n1.nIndex;
      }
    }

    void undo(SolutionState s) {
      List<String> list1 = n1.assignments.get(shift);
      List<String> list2 = n2.assignments.get(shift);

      if (r2 != null) {
        list1.remove(r2);
        list2.add(r2);
        s.roomShiftNurse[input.findRoomIndex(r2)][shift] = n2.nIndex;
      }
      if (r1 != null) {
        list2.remove(r1);
        list1.add(r1);
        s.roomShiftNurse[input.findRoomIndex(r1)][shift] = n1.nIndex;
      }
    }
  }

  /** Selects a move from the operator pool assigned to a branch. */
  /**
   * Branch A: small / targeted changes around the incumbent.
   * The probabilities intentionally favor patient-level local improvement.
   */
  /** Move a delayed patient one or two days earlier, preserving room and OT. */
  /**
   * Small patient relocation: change only one assignment component.  Day moves
   * are limited to +/-2 days, unlike the broad diversification relocation.
   */
  /**
   * Fast insertion used inside Branch A.  It searches only for a structurally
   * feasible placement and leaves objective comparison to the normal evaluator.
   */
  /** Swap complete assignments of two currently scheduled patients. */
  /**
   * Broad relocation changes day, room and theater together.  It respects only
   * the patient's legal admission window up front; the full hard-constraint
   * evaluator decides whether the proposal can survive perturbation/local search.
   */
  /** Existing nurse-room swap extracted as a reusable neighborhood operator. */
  // --- Optuna integration: explicit arguments and machine-readable results ---
  private static String requiredArg(Map<String, String> options, String key) {
    String value = options.get(key);
    if (value == null || value.trim().isEmpty())
      throw new IllegalArgumentException("Missing required option --" + key);
    return value;
  }

  private static double finiteDouble(Map<String, String> options, String key,
      double defaultValue, double minInclusive, double maxInclusive) {
    double value = options.containsKey(key)
        ? Double.parseDouble(options.get(key)) : defaultValue;
    if (!Double.isFinite(value) || value < minInclusive || value > maxInclusive)
      throw new IllegalArgumentException("Invalid --" + key + ": " + value
          + " (expected " + minInclusive + ".." + maxInclusive + ")");
    return value;
  }

  private static int rangedInt(Map<String, String> options, String key,
      int defaultValue, int minInclusive, int maxInclusive) {
    int value = options.containsKey(key)
        ? Integer.parseInt(options.get(key)) : defaultValue;
    if (value < minInclusive || value > maxInclusive)
      throw new IllegalArgumentException("Invalid --" + key + ": " + value);
    return value;
  }

  private static Map<String, String> parseNamedOptions(String[] args) {
    Map<String, String> options = new HashMap<>();
    for (int i = 0; i < args.length; i += 2) {
      if (!args[i].startsWith("--") || i + 1 >= args.length)
        throw new IllegalArgumentException("Expected --name value pairs");
      String key = args[i].substring(2);
      if (options.put(key, args[i + 1]) != null)
        throw new IllegalArgumentException("Duplicate option --" + key);
    }
    java.util.Set<String> allowed = new java.util.HashSet<>(Arrays.asList(
        "instance", "initial-solution", "output", "log", "result", "seconds", "seed",
        "temperature", "final-temperature", "cooling-rate", "ans-enabled",
        "intensification-nurse-rooms", "intensification-cohort-max",
        "intensification-optional-max", "diversification-destroy-count",
        "diversification-repair-samples", "diversification-nurse-block-shifts",
        "diversification-portfolio-remove", "reheating-enabled",
        "reheating-interval-seconds"));
    for (String key : options.keySet())
      if (!allowed.contains(key))
        throw new IllegalArgumentException("Unknown option --" + key);
    return options;
  }

  private static boolean booleanOption(Map<String, String> args,
      String key, boolean defaultValue) {
    if (!args.containsKey(key)) return defaultValue;
    String value = args.get(key);
    if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false"))
      throw new IllegalArgumentException("--" + key + " requires true or false");
    return Boolean.parseBoolean(value);
  }

  private static void runOptuna(String[] args) throws Exception {
    Map<String, String> options = parseNamedOptions(args);
    String instance = requiredArg(options, "instance");
    String initial = requiredArg(options, "initial-solution");
    String output = requiredArg(options, "output");
    String result = requiredArg(options, "result");

    UnifiedSimulatedAnnealing solver =
        new UnifiedSimulatedAnnealing(instance, initial, output);
    solver.timeLimitSeconds = rangedInt(options, "seconds", solver.timeLimitSeconds, 1, 86400);
    solver.rand = new Random(Long.parseLong(options.getOrDefault("seed", "42")));
    solver.initialTemperature = finiteDouble(options, "temperature",
        solver.initialTemperature, 0.000001, 100000000);
    solver.finalTemperature = finiteDouble(options, "final-temperature",
        solver.finalTemperature, 0.000001, 100000000);
    if (solver.finalTemperature > solver.initialTemperature)
      throw new IllegalArgumentException("final-temperature exceeds temperature");
    solver.coolingRate = finiteDouble(options, "cooling-rate", solver.coolingRate,
        0.000001, 1.0);
    solver.setAdaptiveNeighborhoodEnabled(
        booleanOption(options, "ans-enabled", solver.adaptiveNeighborhoodEnabled));
    solver.intensificationNurseRooms = rangedInt(options, "intensification-nurse-rooms",
        solver.intensificationNurseRooms, 2, 50);
    solver.intensificationCohortMax = rangedInt(options, "intensification-cohort-max",
        solver.intensificationCohortMax, 1, 20);
    solver.intensificationOptionalMax = rangedInt(options, "intensification-optional-max",
        solver.intensificationOptionalMax, 1, 5);
    solver.diversificationDestroyCount = rangedInt(options, "diversification-destroy-count",
        solver.diversificationDestroyCount, 2, 15);
    solver.diversificationRepairSamples = rangedInt(options, "diversification-repair-samples",
        solver.diversificationRepairSamples, 1, 20);
    solver.diversificationNurseBlockShifts = rangedInt(options, "diversification-nurse-block-shifts",
        solver.diversificationNurseBlockShifts, 2, 60);
    solver.diversificationPortfolioRemove = rangedInt(options, "diversification-portfolio-remove",
        solver.diversificationPortfolioRemove, 1, 8);
    solver.setReheatingEnabled(booleanOption(options, "reheating-enabled", solver.reheatingEnabled));
    solver.setReheatingIntervalSeconds(rangedInt(options, "reheating-interval-seconds",
        (int) (solver.reheatingIntervalMillis / 1000L), 1, 86400));

    solver.logFilePath = options.get("log");
    java.nio.file.Path resultPath = java.nio.file.Paths.get(result);
    java.nio.file.Path parent = resultPath.toAbsolutePath().getParent();
    if (parent != null) java.nio.file.Files.createDirectories(parent);
    solver.runSimulatedAnnealing();

    JSONObject data = new JSONObject();
    data.put("status", solver.getBestHardViolations() == 0 ? "ok" : "infeasible");
    data.put("best_soft", solver.getBestSoftCost());
    data.put("best_hard", solver.getBestHardViolations());
    data.put("initial_soft", solver.getInitialSoftCost());
    data.put("initial_hard", solver.getInitialHardViolations());
    data.put("runtime_ms", solver.getActualRuntimeMillis());
    data.put("iterations", solver.getCompletedIterations());
    data.put("neighborhood_family", "UNIFIED_MACRO_A5_B4");
    data.put("seed", Long.parseLong(options.getOrDefault("seed", "42")));
    data.put("parameters", new JSONObject(options));
    java.nio.file.Files.write(resultPath, data.toString(2).getBytes(
        java.nio.charset.StandardCharsets.UTF_8));
    System.out.println("OPTUNA_RESULT=" + data.toString());
  }

  // --- Public entry point ---
  public static void runSimulatedAnnealing(String inFile, String solFile, int timeLimitSeconds,
      String logFile, String outFile) {
    try {
      UnifiedSimulatedAnnealing optimizer = new UnifiedSimulatedAnnealing(inFile, solFile, outFile);
      optimizer.timeLimitSeconds = timeLimitSeconds;
      optimizer.logFilePath = logFile;
      optimizer.runSimulatedAnnealing();
    } catch (Exception e) {
      throw new RuntimeException("Pure Simulated Annealing failed", e);
    }
  }

  // Optional convergence-log output path
  public String logFilePath = null;

  public static void main(String[] args) {
    try {
      if (args.length > 0 && args[0].equals("--instance")) {
        runOptuna(args);
        return;
      }
      // Syntax A: standard (inFile, solFile, outFile)
      if (args.length == 3) {
        String inFile = args[0];
        String solFile = args[1];
        String outFile = args[2];
        UnifiedSimulatedAnnealing optimizer = new UnifiedSimulatedAnnealing(inFile, solFile, outFile);
        optimizer.runSimulatedAnnealing();
        return;
      }

      // Syntax B: input instance, time limit in hours, log path, output path,
      // and an optional initial-solution path.
      if (args.length >= 4) {
        String inFile = args[0];
        double maxHour = Double.parseDouble(args[1]);
        String logFile = args[2];
        String outFile = args[3];

        // If no initial solution is supplied, use the conventional default file.
        String solFile;
        if (args.length >= 5) {
          solFile = args[4];
        } else {
          System.out.println("No input solution provided. Using default 'solution.json' for input...");
          solFile = "solution.json";
        }

        runSimulatedAnnealing(inFile, solFile, Math.max(1, (int) Math.round(maxHour * 3600.0)), logFile, outFile);
        return;
      }

      // Default/Fallback
      System.out.println("Usage:");
      System.out.println("  1. java UnifiedSimulatedAnnealing <input.json> <input_sol.json> <output_sol.json>");
      System.out.println("  2. java UnifiedSimulatedAnnealing <input.json> <max_hours> <log.csv> <output_sol.json> [input_sol.json]");
    } catch (Exception e) {
      e.printStackTrace();
      System.exit(1);
    }
  }
}