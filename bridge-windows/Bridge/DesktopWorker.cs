using System.Diagnostics;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
namespace Kike;

// Only loaded in the short-lived worker. COM indices include IUnknown and inherited methods.
internal unsafe sealed class DesktopWorker : IDisposable
{
    [DllImport("dxgi")] static extern int CreateDXGIFactory1(in Guid iid,out nint factory);
    [DllImport("d3d11")] static extern int D3D11CreateDevice(nint adapter,int driver,nint software,uint flags,
        nint levels,uint count,uint sdk,out nint device,out int level,out nint context);
    internal static nint Slot(nint obj,int i)=> (*(nint**)obj)[i];
    internal static void Check(int hr)=>Marshal.ThrowExceptionForHR(hr);
    internal static void Free(nint obj){if(obj!=0)Marshal.Release(obj);}
    nint device,context,dup,stage;
    int rotation;
    Bitmap? last;

    void Open(string monitor){
        Check(CreateDXGIFactory1(new Guid("770aae78-f26f-4dba-a829-253c83d1b387"),out var factory));
        try{
            byte* desc=stackalloc byte[128];
            for(int a=0;;a++){
                nint adapter=0;
                if(((delegate* unmanaged[Stdcall]<nint,int,nint*,int>)Slot(factory,7))(factory,a,&adapter)<0)break;
                try{
                    for(int i=0;;i++){
                        nint output=0;
                        if(((delegate* unmanaged[Stdcall]<nint,int,nint*,int>)Slot(adapter,7))(adapter,i,&output)<0)break;
                        try{
                            Check(((delegate* unmanaged[Stdcall]<nint,byte*,int>)Slot(output,7))(output,desc));
                            if(new string((char*)desc)!=monitor || *(int*)(desc+80)==0)continue;
                            rotation=*(int*)(desc+84);
                            Check(D3D11CreateDevice(adapter,0,0,32,0,0,7,out device,out _,out context));
                            var iid=new Guid("00cddea8-939b-4b83-a340-a685226666cc");
                            Check(Marshal.QueryInterface(output,ref iid,out var output1));
                            try{
                                nint result=0;
                                Check(((delegate* unmanaged[Stdcall]<nint,nint,nint*,int>)Slot(output1,22))(output1,device,&result));
                                dup=result;
                                return;
                            }finally{Free(output1);}
                        }finally{Free(output);}
                    }
                }finally{Free(adapter);}
            }
            throw new InvalidOperationException();
        }finally{Free(factory);}
    }

    [DllImport("user32.dll")] static extern bool RedrawWindow(nint window,nint rect,nint region,uint flags);
    const int WaitTimeout=unchecked((int)0x887A0027);
    const int AccessLost=unchecked((int)0x887A0026);

    static void SavePng(string monitor,Stream output){
        var clock=Stopwatch.StartNew();
        bool refreshed=false;
        for(int attempt=0;attempt<2;attempt++){
            using var source=new DesktopWorker();
            try{
                source.Open(monitor);
                while(clock.ElapsedMilliseconds<800){
                    int left=800-(int)clock.ElapsedMilliseconds;
                    var frame=source.Acquire(Math.Clamp(left,1,60),true);
                    if(frame!=null){
                        frame.Save(output,ImageFormat.Png);
                        return;
                    }
                    if(!refreshed && clock.ElapsedMilliseconds>=240){
                        // Ask DWM for a repaint without moving the pointer or changing focus.
                        RedrawWindow(0,0,0,0x0001|0x0080);
                        refreshed=true;
                    }
                }
                break;
            }catch(COMException ex) when(ex.HResult==AccessLost && attempt==0){
                // A mode switch invalidates the duplication. Dispose before reopening.
            }
        }
        throw new TimeoutException();
    }

    Bitmap Frame()=>Acquire(last==null?2000:0,false)!;
    Bitmap? Acquire(int timeout,bool requirePresentation){
        byte* info=stackalloc byte[64];
        nint resource=0,texture=0;
        int hr=((delegate* unmanaged[Stdcall]<nint,int,byte*,nint*,int>)Slot(dup,8))(dup,timeout,info,&resource);
        if(hr==WaitTimeout && (requirePresentation||last!=null))return last;
        Check(hr);
        try{
            // DXGI_OUTDUPL_FRAME_INFO starts with two LARGE_INTEGERs then AccumulatedFrames.
            // Pointer-only notifications still require ReleaseFrame, but have no desktop pixels.
            if(requirePresentation && (*(long*)info==0 || *(uint*)(info+16)==0))return null;
            var iid=new Guid("6f15aaf2-d208-4e89-9ab4-489535d34f9c");
            Check(Marshal.QueryInterface(resource,ref iid,out texture));
            int* d=stackalloc int[11];
            ((delegate* unmanaged[Stdcall]<nint,int*,void>)Slot(texture,10))(texture,d);
            if(stage==0){
                // D3D11_TEXTURE2D_DESC: staging, CPU read, no bind or shared flags.
                d[7]=3;d[8]=0;d[9]=0x20000;d[10]=0;
                nint t=0;
                Check(((delegate* unmanaged[Stdcall]<nint,int*,nint,nint*,int>)Slot(device,5))(device,d,0,&t));
                stage=t;
            }
            ((delegate* unmanaged[Stdcall]<nint,nint,nint,void>)Slot(context,47))(context,stage,texture);
            byte* mapped=stackalloc byte[24];
            Check(((delegate* unmanaged[Stdcall]<nint,nint,int,int,int,byte*,int>)Slot(context,14))(context,stage,0,1,0,mapped));
            try{
                using var raw=new Bitmap(d[0],d[1],*(int*)(mapped+sizeof(nint)),PixelFormat.Format32bppRgb,*(nint*)mapped);
                last?.Dispose();
                last=raw.Clone(new Rectangle(0,0,d[0],d[1]),PixelFormat.Format32bppRgb);
                if(rotation is >=2 and <=4)last.RotateFlip((RotateFlipType)(rotation-1));
                return last;
            }finally{((delegate* unmanaged[Stdcall]<nint,nint,int,void>)Slot(context,15))(context,stage,0);}
        }finally{
            Free(texture);Free(resource);
            ((delegate* unmanaged[Stdcall]<nint,int>)Slot(dup,14))(dup);
        }
    }
    public void Dispose(){last?.Dispose();Free(stage);Free(dup);Free(context);Free(device);}

    // Pull one fresh image only after the previous image has been consumed.
    internal static int Live(string monitor,int height,int fps){
        try{
            if(!LiveAccess.Valid(height,fps))return 2;
            var screen=Screen.AllScreens.Single(s=>s.DeviceName==monitor);
            var bounds=screen.Bounds;
            using var source=new DesktopWorker();
            source.Open(monitor);
            double scale=Math.Min(1,Math.Min(height*16.0/9/bounds.Width,(double)height/bounds.Height));
            using var target=new Bitmap(Math.Max(1,(int)(bounds.Width*scale)),Math.Max(1,(int)(bounds.Height*scale)),PixelFormat.Format24bppRgb);
            using var graphics=Graphics.FromImage(target);
            graphics.InterpolationMode=System.Drawing.Drawing2D.InterpolationMode.Bilinear;
            var codec=ImageCodecInfo.GetImageEncoders().Single(c=>c.FormatID==ImageFormat.Jpeg.Guid);
            using var options=new EncoderParameters(1);
            options.Param[0]=new EncoderParameter(System.Drawing.Imaging.Encoder.Quality,65L);
            using var jpeg=new MemoryStream(new byte[LiveAccess.MaxFrame],0,LiveAccess.MaxFrame,true,true);
            using var input=Console.OpenStandardInput();
            using var output=Console.OpenStandardOutput();
            var header=new byte[12];
            var clock=Stopwatch.StartNew();
            long due=0;
            bool first=true;
            while(input.ReadByte()==1){
                int delay=(int)(due-clock.ElapsedMilliseconds);
                if(delay>0)Thread.Sleep(delay);
                due=clock.ElapsedMilliseconds+(1000+fps-1)/fps;
                var previous=source.last;
                var frame=source.Acquire(first?100:0,true);
                int size=0;
                if(frame!=null&&!ReferenceEquals(previous,frame)){
                    first=false;
                    graphics.DrawImage(frame,new Rectangle(0,0,target.Width,target.Height));
                    jpeg.SetLength(0);jpeg.Position=0;
                    target.Save(jpeg,codec,options);
                    size=checked((int)jpeg.Length);
                }else if(first){
                    if(clock.ElapsedMilliseconds>2000)return 5;
                    RedrawWindow(0,0,0,0x0081);
                }
                var p=Cursor.Position;
                System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(header,size);
                System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(4),bounds.Contains(p)?(p.X-bounds.X)*65535/Math.Max(1,bounds.Width-1):-1);
                System.Buffers.Binary.BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(8),bounds.Contains(p)?(p.Y-bounds.Y)*65535/Math.Max(1,bounds.Height-1):-1);
                output.Write(header);
                if(size!=0)output.Write(jpeg.GetBuffer(),0,size);
                output.Flush();
            }
            return 0;
        }catch{return 1;}
    }

    internal static void Probe(string monitor){
        for(int k=0;k<2;k++){
            using var data=new MemoryStream();
            SavePng(monitor,data);
            data.Position=0;
            using var image=new Bitmap(data);
            bool nonBlack=false;
            for(int y=0;y<image.Height&&!nonBlack;y+=16)
                for(int x=0;x<image.Width;x+=16)
                    if((image.GetPixel(x,y).ToArgb()&0xffffff)!=0){nonBlack=true;break;}
            Console.WriteLine($"DXGI PNG {k+1}: {image.Width}x{image.Height}, {data.Length} bytes, nonBlack={nonBlack}");
        }
    }
    internal static int Run(string path,string monitor,int seconds,Bitmap? fixture=null){
        try{
            if(seconds!=0&&seconds is not (15 or 30 or 45 or 60))return 2;
            if(seconds==0){
                using var output=new FileStream(path,FileMode.CreateNew,FileAccess.Write,FileShare.None);
                if(fixture==null)SavePng(monitor,output);
                else fixture.Save(output,ImageFormat.Png);
                return 0;
            }
            using var source=new DesktopWorker();
            if(fixture==null)source.Open(monitor);
            var first=fixture??source.Frame();
            using var writer=new Mp4();
            writer.Open(path,first.Width,first.Height);
            var halt=Task.Run(Console.ReadLine);
            var clock=Stopwatch.StartNew();
            Console.WriteLine("recording");
            // Fixed 10 fps timeline. Skip missed deadlines instead of extending the clip.
            long tick=0;
            do{
                var frame=tick==0||fixture!=null?first:source.Frame();
                long next=Math.Min(seconds*10,Math.Max(tick+1,clock.ElapsedMilliseconds/100+1));
                writer.Write(frame,tick,next-tick);
                tick=next;
                int wait=(int)(tick*100-clock.ElapsedMilliseconds);
                if(wait>0)halt.Wait(wait);
                if(halt.IsCompleted){
                    if(halt.Result!="stop")return 3;
                    break;
                }
            }while(tick<seconds*10);
            Console.WriteLine("finalizing");
            writer.Finish();
            return 0;
        }catch(TimeoutException){return 5;}
        catch(Exception ex){return ex.HResult==unchecked((int)0x80070070)?4:1;}
    }
}
