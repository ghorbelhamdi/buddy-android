package app.buddy.assistant;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.io.*;
import static app.buddy.assistant.CachePolicy.*;
class PolicyTest {
    static int checks;
    static void ok(boolean b){if(!b)throw new AssertionError(checks);checks++;}
    public static void main(String[] args)throws Exception {
        long t=20*DAY;
        String valid="v24.24.0-arm64-964aae3f-0/1234abcd";
        ok(cache(1,"http-v2/a/b/c/d/e/"+ "a".repeat(56)+".body"));
        ok(!cache(1,"http-v2/a/b/c/d/e/"+ "a".repeat(56)+".txt"));
        ok(!cache(0,"../../project"));
        ok(!node("v...-arm64-1234-0/1234abcd",1,t));
        ok(!node(valid,t-7*DAY,t));
        ok(!node(valid,t-6*DAY,t));
        ok(node(valid,t-7*DAY-1,t));
        ok(!node(valid,0,t));
        ok(!node(valid,t+1,t));
        ok(!node("../"+valid,1,t));
        ok(!node(valid+"a",1,t));
        ok(!node(valid.replace("arm64","x86"),1,t));
        ok(!warn(250000000)&&warn(250000001));
        for(int l:new int[]{5,8,10,15})ok(!over(l*GB,l)&&over(l*GB+1,l));
        ok(!over(20*GB,0));
        Path base=Files.createDirectory(Paths.get(args[0]).toAbsolutePath().normalize());
        Path cache=base.resolve(ROOTS[0]+"/index-v5/01/02/"+new String(new char[60]).replace('\0','a'));
        Files.createDirectories(cache.getParent());
        try(RandomAccessFile r=new RandomAccessFile(cache.toFile(),"rw")){r.setLength(500000000L);}
        Path old=base.resolve(NODE+"/"+valid);
        Files.createDirectories(old.getParent());
        Files.createFile(old);
        Files.write(cache.resolveSibling("unknown"), new byte[]{1,2,3});
        Files.createSymbolicLink(old.resolveSibling("aaaaaaaa"),cache);
        Files.createFile(old.resolveSibling("readme"));
        Files.createDirectories(base.resolve("root/.cache"));
        Files.createSymbolicLink(base.resolve(ROOTS[1]),cache.getParent());
        CachePolicy task=new CachePolicy(base,()->{});
        ok(!task.safe(base.resolve("../outside")));
        ok(!task.safe(base.resolve(ROOTS[1])));
        task.clean(Probe::record);
        ok(task.bytes==500000000L && Probe.paths.isEmpty());
        try(RandomAccessFile r=new RandomAccessFile(cache.toFile(),"rw")){r.setLength(500000001L);}
        Files.setLastModifiedTime(old,FileTime.fromMillis(System.currentTimeMillis()-8*DAY));
        task.clean(Probe::record);
        ok(Probe.paths.size()==2 && Probe.paths.contains(old)&&Probe.paths.contains(cache));
        for(int stop:new int[]{1,3,4}){
            int[] count={0};
            try{new CachePolicy(base,()->{if(++count[0]==stop)throw new IOException("busy");}).clean(Probe::record);throw new AssertionError();}
            catch(IOException e){ok("busy".equals(e.getMessage())&&Probe.paths.size()==2);}
        }
        int[] visits={0};
        try {
            new CachePolicy(base,()->{
                if (++visits[0]==4) Files.write(cache,new byte[]{1},StandardOpenOption.APPEND);
            }).clean(Probe::record);
            throw new AssertionError("changed file accepted");
        } catch(IOException e) {ok("changed".equals(e.getMessage()) && Probe.paths.size()==2);}
        System.out.println("OK "+checks);
    }
}
class Probe {
    static final java.util.List<Path> paths=new java.util.ArrayList<>();
    static void record(Path p){paths.add(p);}
}
