using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using static Kike.DesktopWorker;
namespace Kike;

internal unsafe sealed class Mp4 : IDisposable
{
    [DllImport("mfplat")] static extern int MFStartup(int version,int flags);
    [DllImport("mfplat")] static extern int MFShutdown();
    [DllImport("mfplat")] static extern int MFCreateSample(out nint sample);
    [DllImport("mfplat")] static extern int MFCreateMemoryBuffer(int size,out nint buffer);
    [DllImport("mfplat")] static extern int MFCreateMediaType(out nint type);
    [DllImport("mfreadwrite",CharSet=CharSet.Unicode,ExactSpelling=true)]
    static extern int MFCreateSinkWriterFromURL(string path,nint stream,nint attributes,out nint writer);
    nint sink;
    int stream,width,height;
    bool started;
    static void Id(nint t,Guid key,Guid val)=>Check(((delegate* unmanaged[Stdcall]<nint,Guid*,Guid*,int>)Slot(t,24))(t,&key,&val));
    static void Number(nint t,Guid key,int val)=>Check(((delegate* unmanaged[Stdcall]<nint,Guid*,int,int>)Slot(t,21))(t,&key,val));
    static void Pair(nint t,Guid key,int a,int b)=>Check(((delegate* unmanaged[Stdcall]<nint,Guid*,long,int>)Slot(t,22))(t,&key,((long)a<<32)|(uint)b));
    void Format(nint t,bool encode){
        Id(t,new("48eba18e-f8c9-4687-bf11-0a74c9f96a8f"),new("73646976-0000-0010-8000-00aa00389b71"));
        Id(t,new("f7e34c9a-42e8-4714-b74b-cb29d72c35e5"),new((encode?"34363248":"00000016")+"-0000-0010-8000-00aa00389b71"));
        Number(t,new("e2724bb8-e676-4806-b4b2-a8d6efb44ccd"),2);
        Pair(t,new("1652c33d-d6b2-4012-b834-72030849a37d"),width,height);
        Pair(t,new("c459a2e8-3d2c-4e44-b132-fee5156c7bb0"),10,1);
        Pair(t,new("c6376a1e-8d0a-4027-be45-6d9a0ad39bb6"),1,1);
        if(encode)Number(t,new("20332624-fb0d-4d9e-bd0d-cbf6786c102e"),4000000);
        else Number(t,new("644b4e48-1e02-4516-b0eb-c01ca9d49ac6"),width*4);
    }
    internal void Open(string path,int w,int h){
        width=w&~1;height=h&~1;
        Check(MFStartup(0x20070,0));started=true;
        Check(MFCreateSinkWriterFromURL(path,0,0,out sink));
        nint input=0,output=0;
        try{
            Check(MFCreateMediaType(out output));Format(output,true);
            int index=0;
            Check(((delegate* unmanaged[Stdcall]<nint,nint,int*,int>)Slot(sink,3))(sink,output,&index));
            stream=index;
            Check(MFCreateMediaType(out input));Format(input,false);
            Check(((delegate* unmanaged[Stdcall]<nint,int,nint,nint,int>)Slot(sink,4))(sink,stream,input,0));
            Check(((delegate* unmanaged[Stdcall]<nint,int>)Slot(sink,5))(sink));
        }finally{Free(input);Free(output);}
    }
    internal void Write(Bitmap frame,long tick,long duration){
        nint buffer=0,sample=0;
        int size=checked(width*height*4);
        try{
            Check(MFCreateMemoryBuffer(size,out buffer));
            byte* data=null;
            Check(((delegate* unmanaged[Stdcall]<nint,byte**,nint,nint,int>)Slot(buffer,3))(buffer,&data,0,0));
            try{
                var bits=frame.LockBits(new Rectangle(0,0,width,height),ImageLockMode.ReadOnly,PixelFormat.Format32bppRgb);
                try{
                    for(int y=0;y<height;y++)
                        Buffer.MemoryCopy((byte*)bits.Scan0+y*bits.Stride,data+y*width*4,width*4,width*4);
                }finally{frame.UnlockBits(bits);}
            }finally{Check(((delegate* unmanaged[Stdcall]<nint,int>)Slot(buffer,4))(buffer));}
            Check(((delegate* unmanaged[Stdcall]<nint,int,int>)Slot(buffer,6))(buffer,size));
            Check(MFCreateSample(out sample));
            Check(((delegate* unmanaged[Stdcall]<nint,nint,int>)Slot(sample,42))(sample,buffer));
            Check(((delegate* unmanaged[Stdcall]<nint,long,int>)Slot(sample,36))(sample,tick*1000000));
            Check(((delegate* unmanaged[Stdcall]<nint,long,int>)Slot(sample,38))(sample,duration*1000000));
            Check(((delegate* unmanaged[Stdcall]<nint,int,nint,int>)Slot(sink,6))(sink,stream,sample));
        }finally{Free(sample);Free(buffer);}
    }
    internal void Finish()=>Check(((delegate* unmanaged[Stdcall]<nint,int>)Slot(sink,11))(sink));
    public void Dispose(){Free(sink);if(started)MFShutdown();}
}
