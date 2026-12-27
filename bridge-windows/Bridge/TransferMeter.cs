using System.Diagnostics;

namespace Kike;

internal sealed class TransferMeter(Action<string> display)
{
    readonly Stopwatch clock=new();
    long last=-250;
    internal void Report(long done,long total){
        if(!clock.IsRunning)clock.Start();
        long now=clock.ElapsedMilliseconds;
        if(done!=total&&now-last<200)return;
        last=now;
        display(Format(done,total,now));
    }
    internal static string Format(long done,long total,long ms){
        string percent=total>0?$"{Math.Clamp(Math.Floor(100d*done/total),0,100):0}%":total==0?"100%":"…";
        string size=total<0?"?":total.ToString("N0");
        return $"{percent}    ·    {done:N0} / {size} bytes    ·    {done/1000d/Math.Max(1,ms):F2} MB/s";
    }
    internal static async Task Copy(Stream source,Stream dest,long total,CancellationToken ct,Action<long,long>? report){
        if(total<0)throw new InvalidDataException();
        byte[] buffer=new byte[65536];
        report?.Invoke(0,total);
        for(long done=0;done<total;){
            int n=await source.ReadAsync(buffer.AsMemory(0,(int)Math.Min(buffer.Length,total-done)),ct);
            if(n==0)throw new EndOfStreamException();
            await dest.WriteAsync(buffer.AsMemory(0,n),ct);
            done+=n;
            report?.Invoke(done,total);
        }
    }
}
