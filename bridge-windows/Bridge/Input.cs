using System.Collections.Concurrent;
using System.Runtime.InteropServices;
using System.Text.Json;

namespace Kike;

internal static class NativeInput
{
    [StructLayout(LayoutKind.Sequential)]
    internal struct Input { public uint type; public Union data; }
    [StructLayout(LayoutKind.Explicit)]
    internal struct Union {
        [FieldOffset(0)] public Mouse mouse;
        [FieldOffset(0)] public Keyboard key;
    }
    [StructLayout(LayoutKind.Sequential)]
    internal struct Mouse { public int x,y,wheel; public uint flags,time; public UIntPtr extra; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct Keyboard { public ushort vk,scan; public uint flags,time; public UIntPtr extra; }

    [DllImport("user32.dll",SetLastError=true)]
    static extern uint SendInput(uint count, Input[] inputs, int size);

    public static void Emit(Input input) {
        if(SendInput(1,[input],Marshal.SizeOf<Input>())!=1)
            throw new InvalidOperationException("SendInput");
    }
    public static Input Key(ushort vk,bool up,ushort scan=0) {
        uint flags=up ? 2u : 0;
        if(vk==0) flags|=4;
        if(vk is >=0x21 and <=0x28 or 0x2C or 0x2D or 0x2E or 0x5B or 0x5D or >=0xAD and <=0xB3) flags|=1;
        return new Input {type=1,data=new Union {key=new Keyboard {vk=vk,scan=scan,flags=flags}}};
    }
    public static Input Pointer(uint flags,int x=0,int y=0,int wheel=0) =>
        new() {data=new Union {mouse=new Mouse {flags=flags,x=x,y=y,wheel=wheel}}};
}

internal sealed class InputState(Action<NativeInput.Input> emit)
{
    readonly HashSet<ushort> keys=new();
    readonly HashSet<uint> buttons=new();
    public static ushort Code(string key) => key switch {
        "Ctrl"=>17,"Alt"=>18,"Shift"=>16,"Win"=>91,"Esc"=>27,"Tab"=>9,
        "Inicio"=>36,"End"=>35,"Ins"=>45,"Del"=>46,"PgUp"=>33,"PgDn"=>34,
        "PrtScr"=>44,"ScrollLock"=>145,"Pause"=>19,"Menu"=>93,"Enter"=>13,
        "<"=>37,"^"=>38,">"=>39,"v"=>40,"Backspace"=>8,"Space"=>32,
        "Mute"=>173,"Vol-"=>174,"Vol+"=>175,"Next"=>176,"Prev"=>177,"PlayPause"=>179,
        _ when key.Length==1 && key[0] is >= 'A' and <= 'Z' or >= '0' and <= '9' => key[0],
        _ when key.StartsWith('F') && int.TryParse(key.AsSpan(1),out int n) && n is >=1 and <=12 => (ushort)(111+n),
        _=>throw new InvalidDataException()
    };
    public void Key(ushort code,bool down) {
        if(down==keys.Contains(code))return;
        emit(NativeInput.Key(code,!down));
        if(down)keys.Add(code); else keys.Remove(code);
    }
    public void Button(uint flag,bool down) {
        if(down==buttons.Contains(flag))return;
        emit(NativeInput.Pointer(down?flag:flag<<1));
        if(down)buttons.Add(flag); else buttons.Remove(flag);
    }
    public void Release() {
        foreach(var flag in buttons.ToArray())try { Button(flag,false); }catch(InvalidOperationException){}
        foreach(var key in keys.Reverse().ToArray())try { Key(key,false); }catch(InvalidOperationException){}
    }
    public void Text(string value) {
        foreach(char unit in value) {
            emit(NativeInput.Key(0,false,unit));
            emit(NativeInput.Key(0,true,unit));
        }
    }
    static string Field(JsonElement p,string name)=>p.GetProperty(name).GetString()??throw new InvalidDataException();
    static int Number(JsonElement p,string name,int max)=>Math.Clamp(p.GetProperty(name).GetInt32(),-max,max);
    internal static int VirtualAxis(int value,int origin,int span,int start,int total){
        long offset=(origin-start)*65535L+Math.Clamp(value,0,65535)*(span-1L);
        return (int)Math.Clamp((offset+(total-1L)/2)/Math.Max(1,total-1),0,65535);
    }
    public string? Apply(string type,JsonElement p) {
        switch(type) {
            case "keyboard.down": case "keyboard.up":
                Key(Code(Field(p,"code")),type=="keyboard.down");break;
            case "keyboard.pin": _=p.GetProperty("pinned").GetBoolean();break; // Pin is enforced by the sender's down/up sequence.
            case "keyboard.text": Text(Field(p,"text"));break;
            case "remote.key":
                var vk=Code(Field(p,"key")); Key(vk,true); Key(vk,false);break;
            case "pointer.move":
                if(p.TryGetProperty("absolute",out var absolute) && absolute.GetBoolean())
                {
                    int x=Math.Max(0,Number(p,"x",65535)),y=Math.Max(0,Number(p,"y",65535));
                    if(p.TryGetProperty("monitor",out var name)){
                        var screen=Screen.AllScreens.Single(s=>s.DeviceName==name.GetString()).Bounds;
                        var desktop=SystemInformation.VirtualScreen;
                        x=VirtualAxis(x,screen.X,screen.Width,desktop.X,desktop.Width);
                        y=VirtualAxis(y,screen.Y,screen.Height,desktop.Y,desktop.Height);
                        emit(NativeInput.Pointer(0xC001,x,y));
                    }else emit(NativeInput.Pointer(0x8001,x,y));
                }
                else emit(NativeInput.Pointer(1,Number(p,"dx",4096),Number(p,"dy",4096)));
                break;
            case "pointer.scroll":
                int unit=p.TryGetProperty("fine",out var fine) && fine.GetBoolean() ? 30 : 120;
                emit(NativeInput.Pointer(0x800,wheel:Number(p,"dy",20)*unit));break;
            case "pointer.button":
                Button(Field(p,"button") switch {"left"=>2u,"right"=>8u,"middle"=>32u,_=>throw new InvalidDataException()},
                    p.GetProperty("down").GetBoolean());break;
            case "clipboard.read":
                var value=Clipboard.GetText(TextDataFormat.UnicodeText);
                if(value.Length>512)throw new InvalidDataException();
                return value;
            case "clipboard.write":
                var text=Field(p,"text");
                if(text.Length is 0 or >512 || text.Contains('\0'))throw new InvalidDataException();
                Clipboard.SetText(text,TextDataFormat.UnicodeText);break;
            case "input.releaseAll":Release();break;
            default:throw new InvalidDataException();
        }
        return null;
    }
}

// Single owner, one ordered STA for SendInput and the Windows clipboard. No idle thread.
internal sealed class InputQueue : IDisposable
{
    static readonly SemaphoreSlim owner=new(1,1);
    readonly BlockingCollection<Action<InputState>> queue=new(8);
    readonly Thread thread;
    int stopped;
    internal InputQueue(Action<NativeInput.Input>? emit=null) {
        if(!owner.Wait(0))throw new InvalidOperationException("Input busy");
        thread=new Thread(()=>{
            var state=new InputState(emit??NativeInput.Emit);
            try {foreach(var work in queue.GetConsumingEnumerable())work(state);}
            finally {state.Release(); owner.Release();}
        }) {IsBackground=true,Name="Bridge input"};
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
    }
    internal Task<string?> Dispatch(string type,JsonElement payload) {
        var t=new TaskCompletionSource<string?>(TaskCreationOptions.RunContinuationsAsynchronously);
        queue.Add(state=>{
            try {
                if(Volatile.Read(ref stopped)!=0)throw new OperationCanceledException();
                t.SetResult(state.Apply(type,payload));
            } catch(Exception e){state.Release();t.SetException(e);}
        });
        return t.Task;
    }
    public void Dispose() {
        if(Interlocked.Exchange(ref stopped,1)==0)queue.CompleteAdding();
        if(Thread.CurrentThread!=thread)thread.Join(1500);
    }
}
