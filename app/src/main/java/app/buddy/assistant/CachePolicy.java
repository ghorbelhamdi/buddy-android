package app.buddy.assistant;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

/** Limit maintenance to known cache layouts under the private Linux root.
 * Unknown formats, links, missing file identities and recent Node entries are left alone.
 * The callback lets host tests record decisions without removing files.
 */
final class CachePolicy {
    static final long DAY = 86400000L, GB = 1000000000L;
    static final String NODE = "tmp/node-compile-cache";
    static final String[] ROOTS = {"root/.npm/_cacache", "root/.cache/pip", NODE};
    static boolean warn(long size) { return size > 250000000L; }
    static boolean over(long size,int limit) {
        return (limit==5 || limit==8 || limit==10 || limit==15) && size > GB*limit;
    }
    static boolean node(String path,long modified,long now) {
        return modified>0 && now>modified && now-modified>7*DAY
            && path.matches("v[0-9]+[.][0-9]+[.][0-9]+-arm64-[0-9a-f]+-[0-9]+/[0-9a-f]{8}");
    }
    static boolean cache(int kind,String path) {
        if(kind==0) return path.matches("(content-v2/sha512/[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f]{124}|index-v5/[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f]{60})");
        return kind==1 && path.matches("http-v2/([a-f0-9]/){5}[0-9a-f]{56}(\\.body)?");
    }
    interface Guard { void check() throws IOException; }
    static final class Entry {
        final Path path;
        final BasicFileAttributes info;
        final boolean node;
        Entry(Path p,BasicFileAttributes a,boolean n){path=p;info=a;node=n;}
    }
    final Path base;
    final Guard guard;
    final List<Entry> files=new ArrayList<>();
    long bytes,freed;
    CachePolicy(Path b,Guard g){base=b;guard=g;}
    static BasicFileAttributes stat(Path p) throws IOException {
        return Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    }
    boolean safe(Path p) throws IOException {
        if(!p.normalize().equals(p)||!p.startsWith(base)||!p.isAbsolute())return false;
        Path dir=p.getRoot();
        for(Path name:p){
            dir=dir.resolve(name);
            if(!stat(dir).isDirectory())return false;
        }
        return true;
    }
    void scan(boolean collect) throws IOException {
        guard.check();
        bytes=0;
        files.clear();
        long now=System.currentTimeMillis();
        for(int i=0;i<ROOTS.length;i++){
            final int kind=i;
            final Path root=base.resolve(ROOTS[i]);
            if(!collect && kind==2)continue;
            try {if(!safe(root))continue;} catch(NoSuchFileException absent){continue;}
            Files.walkFileTree(root,new SimpleFileVisitor<Path>(){
                int count;
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                    if ((count++ & 63) == 0) guard.check();
                    return dir.getNameCount() - root.getNameCount() > 6
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }
                public FileVisitResult visitFile(Path p,BasicFileAttributes a)throws IOException{
                    if((count++ & 63)==0)guard.check();
                    if(a.isRegularFile()){

                        String r=root.relativize(p).toString();
                        boolean known = kind==2 ? node(r,a.lastModifiedTime().toMillis(),now) : cache(kind,r);
                        if (known && kind!=2) bytes=Math.addExact(bytes,a.size());
                        if(collect && known && a.fileKey()!=null)
                            files.add(new Entry(p,a,kind==2));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }
    interface Remove { void file(Path path) throws IOException; }
    void clean(Remove remove) throws IOException {
        freed = 0;
        scan(true);
        for(Entry e:files){
            if(!e.node && bytes<=500000000L)continue;
            guard.check();
            if(!safe(e.path.getParent()))throw new IOException("path");
            BasicFileAttributes a=stat(e.path);
            if(!a.isRegularFile() || !e.info.fileKey().equals(a.fileKey()) ||
               a.size()!=e.info.size() || !a.lastModifiedTime().equals(e.info.lastModifiedTime()))
                throw new IOException("changed");
            if(e.node && !node(base.resolve(NODE).relativize(e.path).toString(),a.lastModifiedTime().toMillis(),System.currentTimeMillis()))continue;
            remove.file(e.path);
            freed+=a.size();
        }
        scan(false);
    }
}
