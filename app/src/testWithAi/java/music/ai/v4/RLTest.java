package music.ai.v4;
import java.util.*;
import java.io.*;
import static music.ai.v4.RLRecommender.*;
public final class RLTest{
 @org.junit.Test public void suppliedRegressionSuite() throws Exception { main(new String[0]); }
 static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
 static Track t(String id,float... v){return new Track(id,"test",v,100000,Collections.emptyMap());}
 static Played done(Track t){return new Played(t,t.durationMs,Outcome.COMPLETED);}
 static Played skip(Track t){return new Played(t,1000,Outcome.SKIPPED);}
 static Context c(Track current,Played... past){return new Context(Arrays.asList(past),current,TimeFeatures.of(1,12,0,0));}
 static void learnTerminal(RLRecommender m,String ev,State s,Played p){m.learn(ev,s,p,null,null);}
 public static void main(String[] args)throws Exception{
   TimeFeatures monday=TimeFeatures.of(1,0,0,0),sun=TimeFeatures.of(7,23,59,59),noon=TimeFeatures.of(1,12,0,0);
   check(Math.abs(monday.timeX-1)<1e-6&&Math.abs(monday.timeY)<1e-6,"midnight coordinates");
   check(Math.abs(noon.timeX+1)<1e-6&&Math.abs(noon.timeY)<1e-6,"noon coordinates");
   check(Math.hypot(sun.timeX-monday.timeX,sun.timeY-monday.timeY)<.001,"midnight continuity");
   double sunMon=Math.hypot(sun.dayX-monday.dayX,sun.dayY-monday.dayY);
   TimeFeatures tue=TimeFeatures.of(2,0,0,0);
   check(Math.abs(sunMon-Math.hypot(tue.dayX-monday.dayX,tue.dayY-monday.dayY))<1e-6,"Sunday Monday neighbors");
   Calendar testCal=Calendar.getInstance(TimeZone.getTimeZone("UTC"));
   testCal.set(2026,Calendar.DECEMBER,20,23,59,59);
   check(TimeFeatures.from(testCal).dayOfWeek==7,"calendar ISO Sunday");
   Track a=t("a",1,0,0,0,0,0),b=t("b",0,1,0,0,0,0),root=t("root",0,0,1,0,0,0),
     x=t("x",0,0,0,1,0,0),y=t("y",0,0,0,0,1,0),p=t("past",0,0,0,0,0,1);
   RLRecommender m=new RLRecommender(6,"test",17);
   State s=m.captureState(c(root));
   RLRecommender timing=new RLRecommender(6,"test",99);
   State am=timing.captureState(new Context(Collections.emptyList(),root,TimeFeatures.of(1,8,0,0)));
   State pm=timing.captureState(new Context(Collections.emptyList(),root,TimeFeatures.of(1,20,0,0)));
   State sat=timing.captureState(new Context(Collections.emptyList(),root,TimeFeatures.of(6,8,0,0)));
   for(int i=0;i<600;i++){
       learnTerminal(timing,"am1"+i,am,done(a));learnTerminal(timing,"am2"+i,am,skip(b));
       learnTerminal(timing,"pm1"+i,pm,skip(a));learnTerminal(timing,"pm2"+i,pm,done(b));
       learnTerminal(timing,"sat1"+i,sat,skip(a));learnTerminal(timing,"sat2"+i,sat,done(b));
   }
   check(timing.score(am,a)>timing.score(am,b)+.8 && timing.score(pm,b)>timing.score(pm,a)+.8,"time-dependent preference");
   check(timing.score(sat,b)>timing.score(sat,a)+.8,"weekday-dependent preference");
   // Real previous v3 class creates a trained legacy snapshot. v4 must preserve old Q and counters.
   music.ai.v3.RLRecommender legacy=new music.ai.v3.RLRecommender(6,"test",7);
   music.ai.v3.RLRecommender.Track oldA=new music.ai.v3.RLRecommender.Track("a","test",new float[]{1,0,0,0,0,0},100000,null);
   music.ai.v3.RLRecommender.Track oldRoot=new music.ai.v3.RLRecommender.Track("root","test",new float[]{0,0,1,0,0,0},100000,null);
   legacy.recordStarted("rootSession","root");
   music.ai.v3.RLRecommender.State oldState=legacy.captureState(new music.ai.v3.RLRecommender.Context(Collections.emptyList(),oldRoot));
   for(int i=0;i<70;i++)legacy.learn("old"+i,oldState,new music.ai.v3.RLRecommender.Played(oldA,100000,music.ai.v3.RLRecommender.Outcome.COMPLETED),null,null);
   RLRecommender upgraded=RLRecommender.restore(legacy.snapshot());
   State upgradedState=upgraded.captureState(c(root));
   check(upgraded.updateCount()==legacy.updateCount(),"migration update count");
   check(upgraded.score(upgradedState,a)==legacy.score(oldState,oldA),"v3 migration preserves Q exactly");
   check(upgraded.score(upgraded.captureState(new Context(Collections.emptyList(),root,TimeFeatures.of(7,0,0,0))),a)==legacy.score(oldState,oldA),"new time connections zero at migration");
   check(!upgraded.recordStarted("rootSession","root"),"migration preserves recorded starts");
   check(reward(s,done(a))==1 && reward(s,skip(a))==-1,"base rewards");
   float initial=m.score(s,a);
   for(int i=0;i<250;i++){learnTerminal(m,"good"+i,s,done(a));learnTerminal(m,"bad"+i,s,skip(b));}
   check(m.score(s,a)>m.score(s,b)+1.0f && m.score(s,a)>initial,"completion/skip learned");
   check(!m.learn("bad249",s,skip(b),null,null),"feedback dedup");
   // Repeat frequency is counted on actual starts, persisted, and frozen for training.
   check(m.recordStarted("a1",a.id),"start accepted");
   check(!m.recordStarted("a1",a.id),"start dedup");
   check(m.captureState(c(root)).recentCount(a.id)==1,"single start");
   float first=reward(m.captureState(c(root)),done(a));
   m.recordStarted("a2",a.id);m.recordStarted("a3",a.id);m.recordStarted("a4",a.id);
   State repeated=m.captureState(c(root));
   check(repeated.recentCount(a.id)==4 && reward(repeated,done(a))<0 && reward(repeated,skip(a))<-1,"frequent repeat makes even complete negative");
   check(first>reward(repeated,done(a)) && s.recentCount(a.id)==0,"frequency penalty increases and original state frozen");
   check(m.score(repeated,a)<m.score(s,a)-2,"penalty part of action value");
   check(m.nextId(new Catalog(Arrays.asList(a,b)),repeated).equals(b.id),"alternative selected over repeated favorite");
   check(m.captureState(c(a,done(a))).repeatPenalty(a.id)>2,"current repeat costs more");
   for(int i=0;i<30;i++)m.recordStarted("later"+i,"new"+i);
   check(m.captureState(c(root)).recentCount(a.id)==0,"repeat window expires");
   // Context effects independent of the identity of the track.
   RLRecommender seq=new RLRecommender(6,"test",42);
   State good=seq.captureState(c(root,done(p))),bad=seq.captureState(c(root,skip(p)));
   for(int i=0;i<350;i++){
      learnTerminal(seq,"ga"+i,good,done(a));learnTerminal(seq,"gb"+i,good,skip(b));
      learnTerminal(seq,"ba"+i,bad,skip(a));learnTerminal(seq,"bb"+i,bad,done(b));
   }
   check(seq.score(good,a)>seq.score(good,b)+.8 && seq.score(bad,b)>seq.score(bad,a)+.8,"history action changes learned choice");
   // Demonstrate BOOTSTRAP: equal immediate reward for a & b, different future outcomes.
   RLRecommender td=new RLRecommender(6,"test",9);
   State begin=td.captureState(c(root));
   State afterA=td.captureState(c(a,done(root))), afterB=td.captureState(c(b,done(root)));
   Catalog onlyX=new Catalog(Collections.singletonList(x)),onlyY=new Catalog(Collections.singletonList(y));
   for(int i=0;i<400;i++){
       learnTerminal(td,"x"+i,afterA,done(x));learnTerminal(td,"y"+i,afterB,skip(y));
       td.learn("tdA"+i,begin,done(a),afterA,onlyX);
       td.learn("tdB"+i,begin,done(b),afterB,onlyY);
   }
   float longA=td.score(begin,a),longB=td.score(begin,b);
   check(longA>longB+.5,"discounted future reward affects action preference even with same immediate reward");
   check(longA>1.1,"nonterminal Q exceeds immediate +1");
   // Restore target network, decisions, dedup and recency.
   byte[] snap=m.snapshot(); RLRecommender restored=RLRecommender.restore(snap);
   check(restored.updateCount()==m.updateCount() && restored.score(s,a)==m.score(s,a),"snapshot weights");
   check(!restored.recordStarted("later29","new29"),"start dedup persisted");
   check(restored.captureState(c(root)).recentCount("new29")==1,"repeat history persisted");
   snap[100]^=1;try{RLRecommender.restore(snap);throw new AssertionError("bad snapshot");}catch(IOException expected){}
   // Model remains adaptive.
   for(int i=0;i<400;i++){learnTerminal(seq,"flipA"+i,good,skip(a));learnTerminal(seq,"flipB"+i,good,done(b));}
   check(seq.score(good,b)>seq.score(good,a)+.8,"taste drift");
   // Benchmark actual nonterminal training with full next-state catalog.
   RLRecommender bench=new RLRecommender(128,"bench",1);Random rand=new Random(1);List<Track> tracks=new ArrayList<>();
   for(int i=0;i<10000;i++){float[] em=new float[128];for(int j=0;j<128;j++)em[j]=rand.nextFloat()-.5f;
       tracks.add(new Track("b"+i,"bench",em,180000,Collections.singletonMap("artist","artist"+i%500)));}
   Catalog catalog=new Catalog(tracks);
   State bs=bench.captureState(c(tracks.get(5),done(tracks.get(0)),skip(tracks.get(1)),done(tracks.get(2)),done(tracks.get(3)),skip(tracks.get(4))));
   State ns=bench.captureState(c(tracks.get(6),skip(tracks.get(1)),done(tracks.get(2)),done(tracks.get(3)),skip(tracks.get(4)),done(tracks.get(5))));
   long[] infer=new long[9],train=new long[9];for(int i=0;i<9;i++){
       long start=System.nanoTime();String id=bench.nextId(catalog,bs);infer[i]=System.nanoTime()-start;
       check(catalog.get(id)!=null,"ID from full catalog");
       start=System.nanoTime();bench.learn("bench"+i,bs,done(tracks.get(6)),ns,catalog);train[i]=System.nanoTime()-start;
   }
   Arrays.sort(infer);Arrays.sort(train);
   System.out.printf(Locale.ROOT,"PASS: clock wrap, weekday wrap, timing preference, weekday preference, v3 migration, reward signs, repeat reward & selection, frozen states, actual-start dedup, 30-track expiry, context, Double-Q future return, snapshot, CRC, drift.%nSame immediate reward +1: Q(a)=%.3f, Q(b)=%.3f from different future rewards.%n128D online %d params, with target %d params; snapshot %d bytes.%n10k tracks: inference median %.2f ms; nonterminal TD-step median %.2f ms (x86_64 JVM).%n",longA,longB,bench.parameterCount(),bench.storedParameterCount(),bench.snapshot().length,infer[4]/1e6,train[4]/1e6);
 }
}
