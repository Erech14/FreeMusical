package music.ai.v4;

import java.io.*;
import java.util.*;
import java.util.zip.CRC32;

/**
 * On-device Double-Q reinforcement learning for local music. Java 8, no dependencies.
 * Context: 5 previous tracks WITH results + current track WITHOUT result.
 * Candidate: precomputed audio embedding, metadata, opaque ID.
 */
public final class RLRecommender {
    public static final int HISTORY = 5, META = 48, HIDDEN = 32;
    private static final int VERSION=4, MAGIC=0x4d414934, MAX_IDS=10000, MAX_EVENTS=256;
    public enum Outcome { SKIPPED, COMPLETED }
    public static final int REPEAT_WINDOW=30, TARGET_SYNC=32;
    public static final float GAMMA=.65f, EPSILON=.08f;
    private final int dimension, featureSize, inputSize;
    private final String embeddingModel;
    private final float[] w1,b1,w2,b2;
    private float intercept, targetIntercept;
    private final float[] tw1,tb1,tw2,tb2;
    private final ArrayDeque<String> recentPlays=new ArrayDeque<>();
    private final LinkedHashSet<String> starts=new LinkedHashSet<>();
    private long updates, decisions;
    private final long seed;
    private static final class Stat {
        int n; Stat(int n){this.n=n;}
    }
    private final LinkedHashMap<String,Stat> stats=new LinkedHashMap<>();
    private final LinkedHashSet<String> events=new LinkedHashSet<>();
    public RLRecommender(int dimension,String embeddingModel,long seed) {
        if(dimension<1||dimension>2048)throw new IllegalArgumentException("embedding dimension: 1..2048");
        this.dimension=dimension;this.embeddingModel=id(embeddingModel);this.seed=seed;
        featureSize=dimension+META+1; inputSize=HISTORY*(featureSize+3)+featureSize+1+4;
        w1=new float[inputSize*HIDDEN];b1=new float[HIDDEN];
        w2=new float[HIDDEN*featureSize];b2=new float[featureSize];
        Random r=new Random(seed);
        for(int i=0;i<w1.length;i++)w1[i]=(r.nextFloat()-.5f)*.22f;
        for(int i=0;i<w2.length;i++)w2[i]=(r.nextFloat()-.5f)*.20f;
        tw1=w1.clone();tb1=b1.clone();tw2=w2.clone();tb2=b2.clone();
    }
    private static String id(String id) {
        if(id==null||id.isEmpty()||id.length()>256)throw new IllegalArgumentException("invalid ID or model name");
        return id;
    }
    private static int hash(String s) {
        int h=0x811c9dc5;
        for(int i=0;i<s.length();i++){h^=s.charAt(i);h*=0x01000193;}
        h^=h>>>16;h*=0x85ebca6b;return h^(h>>>13);
    }
    private static void token(float[] v,int d,String s,float scale) {
        int h=hash(s);
        int p=(h&0x7fffffff)%META;
        v[d+p]+=h<0?-scale:scale;
    }
    public static final class Track {
        public final String id, embeddingModel;
        public final long durationMs;
        public final Map<String,String> metadata;
        private final int dimension;
        private final float[] f;
        public float[] embedding(){return Arrays.copyOf(f,dimension);}
        /**
         * Precomputed embedding, all tracks must share the same embedding model/version.
         * Metadata keys can be title, artist, album, genre, year etc. Duration in ms.
         */
        public Track(String id,String embeddingModel,float[] embedding,long durationMs,Map<String,String> metadata) {
            this.id=id(id);this.embeddingModel=id(embeddingModel);
            if(embedding==null||embedding.length<1||embedding.length>2048||durationMs<=0)
                throw new IllegalArgumentException("invalid embedding/duration");
            this.dimension=embedding.length;this.durationMs=durationMs;
            TreeMap<String,String> copy=new TreeMap<>();
            if(metadata!=null)for(Map.Entry<String,String> e:metadata.entrySet()){
                if(e.getKey()!=null&&e.getValue()!=null)copy.put(e.getKey(),e.getValue());
            }
            this.metadata=Collections.unmodifiableMap(copy);
            f=new float[dimension+META+1];
            double norm=0;
            for(float v:embedding){if(!finite(v))throw new IllegalArgumentException("non-finite embedding");norm+=(double)v*v;}
            if(norm<=0)throw new IllegalArgumentException("zero embedding");
            double inv=1/Math.sqrt(norm);
            for(int i=0;i<dimension;i++)f[i]=(float)(embedding[i]*inv);
            // ID primarily identifies the selected track, with a weak hashed feature for exact identity.
            token(f,dimension,"id:"+id,.35f);
            for(Map.Entry<String,String> e:copy.entrySet()){
                String key=e.getKey().toLowerCase(Locale.ROOT).trim(),val=e.getValue().toLowerCase(Locale.ROOT).trim();
                if(val.isEmpty())continue;
                if(val.length()>512)val=val.substring(0,512);
                token(f,dimension,key+":"+val,1f);
                for(String s:val.split("[^\\p{L}\\p{N}]+"))if(!s.isEmpty())token(f,dimension,key+"/word:"+s,.30f);
            }
            double n=0;
            for(int i=dimension;i<dimension+META;i++)n+=f[i]*f[i];
            float scale=(float)(.5/Math.sqrt(Math.max(1,n)));
            for(int i=dimension;i<dimension+META;i++)f[i]*=scale;
            f[f.length-1]=(float)Math.min(.5,.25*Math.log1p(durationMs/180000.0));
        }
    }
    public static final class Played {
        public final Track track; public final long positionMs; public final Outcome outcome;
        /** Final position actually reached by the listener, clamped to track duration. */
        public Played(Track track,long positionMs,Outcome outcome) {
            this.track=Objects.requireNonNull(track);this.outcome=Objects.requireNonNull(outcome);
            if(positionMs<0||positionMs>track.durationMs)throw new IllegalArgumentException("invalid position");
            if(outcome==Outcome.COMPLETED && positionMs!=track.durationMs)
                throw new IllegalArgumentException("completion position must equal duration");
            this.positionMs=positionMs;
        }
        public float fraction(){return (float)((double)positionMs/track.durationMs);}
    }
    /**
     * Two cyclic XY pairs. ISO day Monday=1 ... Sunday=7, local wall-clock time.
     * Coordinates are immutable, and must be saved with the original decision state.
     */
    public static final class TimeFeatures {
        public final int dayOfWeek,secondOfDay;
        public final float dayX,dayY,timeX,timeY;
        private TimeFeatures(int day,int seconds){
            if(day<1||day>7||seconds<0||seconds>=86400)throw new IllegalArgumentException("invalid local weekday/time");
            dayOfWeek=day;secondOfDay=seconds;
            double weekAngle=2*Math.PI*(day-1)/7.0,dayAngle=2*Math.PI*seconds/86400.0;
            dayX=(float)Math.cos(weekAngle);dayY=(float)Math.sin(weekAngle);
            timeX=(float)Math.cos(dayAngle);timeY=(float)Math.sin(dayAngle);
        }
        public static TimeFeatures of(int isoDay,int hour,int minute,int second){
            if(hour<0||hour>23||minute<0||minute>59||second<0||second>59)
                throw new IllegalArgumentException("invalid clock time");
            return new TimeFeatures(isoDay,3600*hour+60*minute+second);
        }
        public static TimeFeatures from(Calendar localCalendar){
            Objects.requireNonNull(localCalendar);
            int iso=(localCalendar.get(Calendar.DAY_OF_WEEK)+5)%7+1;
            return of(iso,localCalendar.get(Calendar.HOUR_OF_DAY),localCalendar.get(Calendar.MINUTE),localCalendar.get(Calendar.SECOND));
        }
        public static TimeFeatures now(){return from(Calendar.getInstance());}
        public float[] xy(){return new float[]{dayX,dayY,timeX,timeY};}
    }

    public static final class Context {
        public final List<Played> history; public final Track current; public final TimeFeatures time;
        /** Oldest -> newest, among tracks preceding current. May be shorter at startup. */
        public Context(List<Played> history,Track current,TimeFeatures time) {
            Objects.requireNonNull(history);
            if(history.size()>HISTORY)throw new IllegalArgumentException("max 5 previous tracks");
            ArrayList<Played> copy=new ArrayList<>(history);
            for(Played p:copy)Objects.requireNonNull(p);
            this.history=Collections.unmodifiableList(copy);this.current=current;this.time=Objects.requireNonNull(time);
        }
    }
    /**
     * Immutable state captured at decision time, including internally maintained repeat counts.
     * Public input remains only Context; no other user signals required.
     */
    public static final class State {
        public final Context context;
        private final Map<String,Integer> repeatCounts;
        private State(Context context,Map<String,Integer> counts){
            this.context=context;this.repeatCounts=Collections.unmodifiableMap(counts);
        }
        public int recentCount(String id){return repeatCounts.getOrDefault(id,0);}
        /** Store alongside original Context in the app's durable pending-decision record. */
        public Map<String,Integer> savedRepeatCounts(){return repeatCounts;}
        public float repeatPenalty(String id){
            int n=recentCount(id);
            boolean immediate=context.current!=null&&context.current.id.equals(id);
            return Math.min(2.4f,.60f*n+(immediate?.45f:0f));
        }
    }
    /** Record only a track actually started playing. A prefetched recommendation is not a play. */
    public synchronized boolean recordStarted(String sessionId,String trackId){
        id(sessionId);id(trackId);
        if(!starts.add(sessionId))return false;
        while(starts.size()>MAX_EVENTS)starts.remove(starts.iterator().next());
        recentPlays.addLast(trackId);
        while(recentPlays.size()>REPEAT_WINDOW)recentPlays.removeFirst();
        return true;
    }
    public synchronized State captureState(Context context){
        Objects.requireNonNull(context);
        Map<String,Integer> counts=new HashMap<>(),contextCounts=new HashMap<>();
        for(String id:recentPlays)counts.merge(id,1,Integer::sum);
        for(Played p:context.history){validate(p.track);contextCounts.merge(p.track.id,1,Integer::sum);}
        if(context.current!=null){validate(context.current);contextCounts.merge(context.current.id,1,Integer::sum);}
        // Max instead of sum: the last six context entries usually overlap the internal window.
        for(Map.Entry<String,Integer> e:contextCounts.entrySet())
            counts.merge(e.getKey(),e.getValue(),Math::max);
        return new State(context,counts);
    }
    public synchronized State capturePlaybackState(Context context) {
        Map<String,Integer> counts = new HashMap<>();
        for (String id : recentPlays) counts.merge(id, 1, Integer::sum);
        return restoreState(context, counts);
    }
    /** Reconstitute a previously captured state, NOT the current rolling repeat window. */
    public synchronized State restoreState(Context context,Map<String,Integer> savedCounts){
        Objects.requireNonNull(context);Objects.requireNonNull(savedCounts);
        if(savedCounts.size()>REPEAT_WINDOW+HISTORY+1)throw new IllegalArgumentException("too many repeat records");
        for(Played p:context.history)validate(p.track);
        if(context.current!=null)validate(context.current);
        Map<String,Integer> copy=new HashMap<>();
        for(Map.Entry<String,Integer> e:savedCounts.entrySet()){
            id(e.getKey());
            if(e.getValue()==null||e.getValue()<1||e.getValue()>REPEAT_WINDOW)throw new IllegalArgumentException("invalid repeat count");
            copy.put(e.getKey(),e.getValue());
        }
        return new State(context,copy);
    }
    public static float reward(State original,Played result){
        return (result.outcome==Outcome.COMPLETED?1f:-1f)-original.repeatPenalty(result.track.id);
    }
    public static final class Catalog {
        private final List<Track> tracks;
        private final Map<String,Track> byId;
        public Catalog(Collection<Track> input) {
            LinkedHashMap<String,Track> map=new LinkedHashMap<>();
            for(Track t:input)if(map.put(t.id,t)!=null)throw new IllegalArgumentException("duplicate track ID: "+t.id);
            byId=Collections.unmodifiableMap(map);tracks=Collections.unmodifiableList(new ArrayList<>(map.values()));
        }
        public Track get(String id){return byId.get(id);}
        public int size(){return tracks.size();}
    }
    public int embeddingDimension(){return dimension;}
    public String embeddingModel(){return embeddingModel;}
    public long parameterCount(){return (long)w1.length+b1.length+w2.length+b2.length+1;}
    public long storedParameterCount(){return parameterCount()*2;}
    public synchronized long updateCount(){return updates;}
    private void validate(Track t){
        if(t.dimension!=dimension||!t.embeddingModel.equals(embeddingModel))
            throw new IllegalArgumentException("incompatible embedding model/dimension: "+t.id);
    }
    private static boolean finite(float x){return !Float.isNaN(x)&&!Float.isInfinite(x);}
    private static float clamp(float x){return Math.max(-5f,Math.min(5f,x));}
    private static float boundQ(float x){return Math.max(-10f,Math.min(10f,x));}
    private static float dot(float[] a,float[] b){
        float s=0;for(int i=0;i<a.length;i++)s+=a[i]*b[i];return s;
    }
    private static final class Forward {
        final float[] x,h,q,prior;
        Forward(int input,int hidden,int feature){x=new float[input];h=new float[hidden];q=new float[feature];prior=new float[feature];}
    }
    private Forward forward(Context c,boolean target){
        float[] a1=target?tw1:w1,ab1=target?tb1:b1,a2=target?tw2:w2,ab2=target?tb2:b2;
        Objects.requireNonNull(c);
        Forward z=new Forward(inputSize,HIDDEN,featureSize);
        int stride=featureSize+3, start=HISTORY-c.history.size();
        // Left padding means newest event is always at position 4.
        for(int i=0;i<c.history.size();i++){
            Played p=c.history.get(i);validate(p.track);
            int at=(start+i)*stride;
            System.arraycopy(p.track.f,0,z.x,at,featureSize);
            z.x[at+featureSize]=p.fraction();
            z.x[at+featureSize+1]=p.outcome==Outcome.COMPLETED?1:-1;
            z.x[at+featureSize+2]=1; // present flag
            // Fixed cold-start prior: completed tracks and recent taste; early skipped tracks repel.
            float recency=(float)(start+i+1)/HISTORY;
            float strength=(p.outcome==Outcome.COMPLETED?.35f:-.35f*(1-p.fraction()))*recency/HISTORY;
            for(int k=0;k<dimension;k++)z.prior[k]+=strength*p.track.f[k];
        }
        if(c.current!=null){
            validate(c.current);int at=HISTORY*stride;
            System.arraycopy(c.current.f,0,z.x,at,featureSize);z.x[at+featureSize]=1;
            // current block has no position or outcome.
            for(int k=0;k<dimension;k++)z.prior[k]+=.35f*c.current.f[k];
        }
        // Append cyclic context after the old v3 inputs, allowing lossless v3 weight migration.
        int tail=inputSize-4;
        z.x[tail]=c.time.dayX;z.x[tail+1]=c.time.dayY;
        z.x[tail+2]=c.time.timeX;z.x[tail+3]=c.time.timeY;
        System.arraycopy(ab1,0,z.h,0,HIDDEN);
        for(int i=0;i<inputSize;i++){
            float x=z.x[i];if(x==0)continue;int base=i*HIDDEN;
            for(int j=0;j<HIDDEN;j++)z.h[j]+=x*a1[base+j];
        }
        for(int j=0;j<HIDDEN;j++)z.h[j]=(float)Math.tanh(z.h[j]);
        for(int k=0;k<featureSize;k++)z.q[k]=ab2[k]+z.prior[k];
        for(int j=0;j<HIDDEN;j++){
            int base=j*featureSize;float h=z.h[j];
            for(int k=0;k<featureSize;k++)z.q[k]+=h*a2[base+k];
        }
        return z;
    }
    // Q predicts total discounted reward, not a probability. Known repeat cost is an explicit term.
    private float q(Forward z,State state,Track t,boolean target){
        return (target?targetIntercept:intercept)+dot(z.q,t.f)-state.repeatPenalty(t.id);
    }
    public synchronized float score(State state,Track candidate){
        validate(candidate);return q(forward(state.context,false),state,candidate,false);
    }
    private Track greedy(Catalog catalog,State state,Forward z){
        Track best=null;float value=-Float.MAX_VALUE;
        for(Track t:catalog.tracks){
            validate(t);
            float v=q(z,state,t,false);
            if(v>value){value=v;best=t;}
        }
        return best;
    }
    /** One ID from the current catalog. Epsilon exploration restricted to fresh tracks if possible. */
    public synchronized String nextId(Catalog catalog,State state){
        if(catalog.tracks.isEmpty())return null;
        Forward z=forward(state.context,false);
        Random random=new Random(seed+0x9e3779b97f4a7c15L*decisions++);
        Track best=greedy(catalog,state,z);
        if(random.nextFloat()<EPSILON){
            Track sample=null;int n=0;
            for(Track t:catalog.tracks){
                // Explore without deliberately replaying a recent song.
                if(state.recentCount(t.id)==0 && random.nextInt(++n)==0)sample=t;
            }
            if(sample!=null)return sample.id;
        }
        return best.id;
    }
    public synchronized String nextId(Catalog catalog,Context context){return nextId(catalog,captureState(context));}

    public synchronized Track bootstrapAction(Catalog catalog, State state) {
        return greedy(catalog, state, forward(state.context, false));
    }

    /**
     * Online Double-Q TD(0). Original state frozen when action was selected,
     * nextState is the state at which the next action will be chosen, or null if terminal.
     * The action is the track whose actual outcome was observed. No fake negatives.
     */
    public synchronized boolean learn(String eventId,State original,Played result,State nextState,Catalog nextCatalog){
        id(eventId);Objects.requireNonNull(original);Objects.requireNonNull(result);validate(result.track);
        if(events.contains(eventId))return false;
        if(nextState!=null&&nextCatalog==null)throw new IllegalArgumentException("nonterminal transition requires catalog");
        Forward z=forward(original.context,false);
        float target=reward(original,result);
        if(nextState!=null&&!nextCatalog.tracks.isEmpty()){
            Forward nextOnline=forward(nextState.context,false);
            Track nextBest=greedy(nextCatalog,nextState,nextOnline);
            Forward nextTarget=forward(nextState.context,true);
            target+=GAMMA*boundQ(q(nextTarget,nextState,nextBest,true));
        }
        // Huber TD loss: derivative clipped at 1, plus small update and target network for stability.
        float err=Math.max(-1f,Math.min(1f,q(z,original,result.track,false)-target));
        float lr=.025f, reg=.0002f;
        float[] dh=new float[HIDDEN];
        for(int k=0;k<featureSize;k++){
            float dq=err*result.track.f[k];b2[k]=clamp(b2[k]-lr*dq);
            for(int j=0;j<HIDDEN;j++){
                int at=j*featureSize+k;dh[j]+=dq*w2[at];
                w2[at]=clamp(w2[at]-lr*(dq*z.h[j]+reg*w2[at]));
            }
        }
        for(int j=0;j<HIDDEN;j++){
            dh[j]*=1-z.h[j]*z.h[j];b1[j]=clamp(b1[j]-lr*dh[j]);
        }
        for(int i=0;i<inputSize;i++){
            float x=z.x[i];if(x==0)continue;
            int base=i*HIDDEN;
            for(int j=0;j<HIDDEN;j++){
                int at=base+j;w1[at]=clamp(w1[at]-lr*(dh[j]*x+reg*w1[at]));
            }
        }
        intercept=clamp(intercept-lr*.2f*err);
        Stat st=stats.remove(result.track.id);
        if(st==null)st=new Stat(0);st.n=Math.min(1000000,st.n+1);stats.put(result.track.id,st);
        while(stats.size()>MAX_IDS)stats.remove(stats.keySet().iterator().next());
        events.add(eventId);while(events.size()>MAX_EVENTS)events.remove(events.iterator().next());
        updates++;if(updates%TARGET_SYNC==0)syncTarget();
        return true;
    }
    private void syncTarget(){
        System.arraycopy(w1,0,tw1,0,w1.length);System.arraycopy(b1,0,tb1,0,b1.length);
        System.arraycopy(w2,0,tw2,0,w2.length);System.arraycopy(b2,0,tb2,0,b2.length);
        targetIntercept=intercept;
    }

    public synchronized byte[] snapshot()throws IOException {
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        DataOutputStream d=new DataOutputStream(buf);
        d.writeInt(MAGIC);d.writeInt(VERSION);d.writeInt(dimension);d.writeUTF(embeddingModel);d.writeLong(seed);
        d.writeLong(updates);d.writeLong(decisions);d.writeFloat(intercept);d.writeFloat(targetIntercept);
        for(float[] arr:new float[][]{w1,b1,w2,b2,tw1,tb1,tw2,tb2})for(float x:arr)d.writeFloat(x);
        d.writeInt(stats.size());
        for(Map.Entry<String,Stat> e:stats.entrySet()){d.writeUTF(e.getKey());d.writeInt(e.getValue().n);}
        d.writeInt(events.size());for(String s:events)d.writeUTF(s);
        d.writeInt(starts.size());for(String s:starts)d.writeUTF(s);
        d.writeInt(recentPlays.size());for(String s:recentPlays)d.writeUTF(s);
        d.flush();CRC32 crc=new CRC32();crc.update(buf.toByteArray());d.writeLong(crc.getValue());d.flush();
        return buf.toByteArray();
    }
    public static RLRecommender restore(byte[] bytes)throws IOException {
        if(bytes==null||bytes.length<44||bytes.length>32*1024*1024)throw new IOException("invalid model size");
        int len=bytes.length-8;CRC32 crc=new CRC32();crc.update(bytes,0,len);
        DataInputStream check=new DataInputStream(new ByteArrayInputStream(bytes,len,8));
        if(crc.getValue()!=check.readLong())throw new IOException("CRC mismatch");
        DataInputStream d=new DataInputStream(new ByteArrayInputStream(bytes,0,len));
        int magic=d.readInt(),version=d.readInt();
        boolean legacy=magic==0x4d414933&&version==3;
        if(!legacy&&(magic!=MAGIC||version!=VERSION))throw new IOException("unsupported model version");
        int dim=d.readInt();String model=readId(d);long seed=d.readLong();
        if(dim<1||dim>2048)throw new IOException("invalid dimension");
        RLRecommender m=new RLRecommender(dim,model,seed);
        m.updates=d.readLong();m.decisions=d.readLong();
        if(m.updates<0||m.decisions<0)throw new IOException("invalid counters");
        m.intercept=readFloat(d);m.targetIntercept=readFloat(d);
        for(float[] arr:new float[][]{m.w1,m.b1,m.w2,m.b2,m.tw1,m.tb1,m.tw2,m.tb2}){
            int oldLength=legacy&&(arr==m.w1||arr==m.tw1)?arr.length-4*HIDDEN:arr.length;
            for(int i=0;i<oldLength;i++)arr[i]=readFloat(d);
            // Start new time connections at zero, preserve all existing choices.
            for(int i=oldLength;i<arr.length;i++)arr[i]=0f;
        }
        int n=count(d,MAX_IDS);
        for(int i=0;i<n;i++){
            String id=readId(d);int seen=d.readInt();
            if(seen<1||seen>1000000||m.stats.put(id,new Stat(seen))!=null)throw new IOException("invalid stat");
        }
        n=count(d,MAX_EVENTS);for(int i=0;i<n;i++)if(!m.events.add(readId(d)))throw new IOException("duplicate event");
        n=count(d,MAX_EVENTS);for(int i=0;i<n;i++)if(!m.starts.add(readId(d)))throw new IOException("duplicate start");
        n=count(d,REPEAT_WINDOW);for(int i=0;i<n;i++)m.recentPlays.addLast(readId(d));
        if(d.available()!=0)throw new IOException("unexpected data");return m;
    }
    private static int count(DataInputStream d,int max)throws IOException{
        int n=d.readInt();if(n<0||n>max)throw new IOException("invalid count");return n;
    }
    private static float readFloat(DataInputStream d)throws IOException{
        float f=d.readFloat();if(!finite(f)||Math.abs(f)>5)throw new IOException("invalid weight");return f;
    }
    private static String readId(DataInputStream d)throws IOException{
        String s=d.readUTF();if(s.isEmpty()||s.length()>256)throw new IOException("invalid ID");return s;
    }
}
