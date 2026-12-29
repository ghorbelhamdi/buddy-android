package app.buddy.assistant;
final class DesktopBubbleLayoutTest {
    public static void main(String[] args) {
        int n = 0;
        for (int[] viewport : new int[][]{{360,640},{1280,720},{1920,1080},{3440,1440},{3840,1080}}) {
            int w=viewport[0],h=viewport[1];
            for(int x : new int[]{8,w/2,w-86}) for(int y : new int[]{8,h/2,h-86}) {
                int[] p=DesktopBubbleLayout.panel(w,h,x,y,440,560,82,8);
                if(p[0]<8||p[1]<8||p[2]>440||p[3]>560||p[0]+p[2]>w-8||p[1]+p[3]>h-8) throw new AssertionError(java.util.Arrays.toString(p));
                n++;
            }
        }
        System.out.println("desktop panel: "+n+" cases");
    }
}
