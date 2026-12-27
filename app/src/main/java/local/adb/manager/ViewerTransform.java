package local.adb.manager;

// Pan is stored in image units so resizing never changes the center of interest.
final class ViewerTransform {
    float left,top,width,height;
    private float zoom=1,u=.5f,v=.5f;
    private int w,h,iw,ih;
    void layout(int w,int h,int iw,int ih){
        this.w=w;this.h=h;this.iw=iw;this.ih=ih;
        float scale=Math.min(w/(float)iw,h/(float)ih)*zoom;
        width=iw*scale;height=ih*scale;
        left=w*.5f-u*width;top=h*.5f-v*height;
    }
    void fit(){zoom=1;u=v=.5f;if(iw>0)layout(w,h,iw,ih);}
    void change(float x,float y,float nextX,float nextY,float ratio){
        if(width<=0||height<=0)return;
        float old=zoom;
        zoom=Math.max(.12f,Math.min(12,zoom*ratio));
        u=clamp((x-left)/width+(w*.5f-nextX)*old/(width*zoom),w,width*zoom/old);
        v=clamp((y-top)/height+(h*.5f-nextY)*old/(height*zoom),h,height*zoom/old);
        layout(w,h,iw,ih);
    }
    private float clamp(float p,float viewport,float extent){
        float limit=.5f+viewport*.5f/extent-Math.min(.2f,.08f*viewport/extent);
        return Math.max(.5f-limit,Math.min(.5f+limit,p));
    }
}
