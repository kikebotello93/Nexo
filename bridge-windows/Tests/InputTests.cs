using Kike;
using System.Text.Json;
using static Kike.NativeInput;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Collections.Concurrent;

static class InputTests
{
    internal static async Task Timeout(Trust trust,X509Certificate2 phone,ConcurrentQueue<Input> packets,CancellationToken ct)
    {
        using var ws=new ClientWebSocket();
        ws.Options.ClientCertificates.Add(phone);
        ws.Options.RemoteCertificateValidationCallback=(_,cert,_,_)=>cert?.GetCertHashString(HashAlgorithmName.SHA256)==trust.Id;
        await ws.ConnectAsync(new Uri("wss://127.0.0.1:41793/v1"),ct);
        int seq=0;
        async Task Send(string type,object payload) {
            var request=JsonSerializer.SerializeToUtf8Bytes(new {v=1,session="cut",seq=++seq,target=trust.Id,type,payload});
            await ws.SendAsync(request.AsMemory(),WebSocketMessageType.Text,true,ct);
            byte[] data=new byte[4096];
            var reply=await ws.ReceiveAsync(data.AsMemory(),ct);
            using var json=JsonDocument.Parse(data.AsMemory(0,reply.Count));
            var result=json.RootElement.GetProperty("payload");
            if(!result.GetProperty("ok").GetBoolean() || result.TryGetProperty("error",out var error) && error.ValueKind!=JsonValueKind.Null)
                throw new Exception("WSS input failed");
        }
        await Send("session.open",new {capabilities=new[]{"input"}});
        await Send("keyboard.down",new {code="Ctrl"});
        await Send("keyboard.pin",new {pinned=true});
        await Send("pointer.button",new {button="left",down=true});
        if(packets.Count!=2)throw new Exception("missing down");
        await Task.Delay(6000,ct); // Silent peer: no close frame or release message.
        var events=packets.ToArray();
        if(events.Length!=4 || events[2].data.mouse.flags!=4 ||
           events[3].data.key.vk!=17 || events[3].data.key.flags!=2)
            throw new Exception("stuck input");
        Console.WriteLine("PASS WSS silence releases pinned Ctrl and left after 5s");
    }
    internal static void Run()
    {
        void Assert(bool condition) { if(!condition)throw new Exception("Input test failed"); }
        string[] names="Inicio End Ins Del PgUp PgDn PrtScr ScrollLock Pause Menu < ^ > v Ctrl Alt Shift Win C V S Vol+ Vol- Mute PlayPause Prev Next".Split();
        int[] codes=[36,35,45,46,33,34,44,145,19,93,37,38,39,40,17,18,16,91,67,86,83,175,174,173,179,177,176];
        for(int i=0;i<names.Length;i++)Assert(InputState.Code(names[i])==codes[i]);
        for(int i=1;i<=12;i++)Assert(InputState.Code("F"+i)==111+i);
        Assert(System.Runtime.InteropServices.Marshal.SizeOf<Input>()==(IntPtr.Size==8?40:28));
        Assert(Key(36,true).data.key.flags==3 && Key(17,false).data.key.flags==0);
        Console.WriteLine("PASS Win32 mapping and ABI");
        List<Input> events=new();
        var state=new InputState(events.Add);
        Assert(InputState.VirtualAxis(0,-1920,1920,-1920,3840)==0);
        Assert(InputState.VirtualAxis(65535,0,1920,-1920,3840)==65535);
        state.Apply("pointer.move",JsonSerializer.SerializeToElement(new {dx=23,dy=-17}));
        Assert(events.Single().data.mouse.x==23&&events.Single().data.mouse.y==-17);
        events.Clear();
        state.Apply("pointer.move",JsonSerializer.SerializeToElement(new {absolute=true,x=32000,y=15000,monitor=Screen.PrimaryScreen!.DeviceName}));
        Assert(events.Single().data.mouse.flags==0xC001);
        events.Clear();
        Console.WriteLine("PASS pointer relative and virtual desktop coordinates");
        const string sample="Mañana, café y ñ";
        state.Text(sample);
        Assert(events.Count==sample.Length*2);
        for(int i=0;i<sample.Length;i++) {
            Assert(events[2*i].data.key.scan==sample[i] && events[2*i].data.key.flags==4);
            Assert(events[2*i+1].data.key.flags==6);
        }
        Console.WriteLine("PASS Unicode");
        events.Clear();
        using(var queue=new InputQueue(events.Add)) {
            void Send(string type,object p)=>queue.Dispatch(type,JsonSerializer.SerializeToElement(p)).GetAwaiter().GetResult();
            Send("keyboard.down",new {code="Ctrl"});
            Send("keyboard.pin",new {pinned=true});
            Send("keyboard.down",new {code="Ctrl"});
            Send("pointer.button",new {button="left",down=true});
        }
        Assert(events.Count==4 && events[2].data.mouse.flags==4 && events[3].data.key.flags==2);
        events.Clear();
        state.Key(91,true);state.Button(8,true);state.Release();state.Release();
        Assert(events.Count==4 && events.Last().data.key.flags==3);
        Console.WriteLine("PASS releaseAll and disconnect with pinned Ctrl + drag");
    }
}
