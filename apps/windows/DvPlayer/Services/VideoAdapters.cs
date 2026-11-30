using System.Runtime.InteropServices;

namespace DvPlayer.Services;

/// <summary>
/// 枚举系统里的 D3D11 显卡，供「硬件解码用哪块显卡」设置使用。
///
/// 直接走 DXGI（<c>IDXGIFactory1.EnumAdapters1</c>），拿到的就是 mpv
/// <c>--d3d11-adapter</c> 匹配的那份 <c>DXGI_ADAPTER_DESC1.Description</c>，
/// 不用再靠 WMI / 显示设备名去猜。mpv 按「前缀、忽略大小写」匹配，
/// 传完整描述一定命中。
///
/// 枚举失败（没有 DXGI / 远程会话异常）时返回空表，调用方回退到「自动」。
/// </summary>
public static class VideoAdapters
{
    private const uint DXGI_ADAPTER_FLAG_SOFTWARE = 0x2;

    /// <summary>所有非软件渲染器的显卡描述（DXGI 顺序，集显通常在前）。</summary>
    public static IReadOnlyList<string> All()
    {
        var names = new List<string>();
        try
        {
            var iid = typeof(IDXGIFactory1).GUID;
            if (CreateDXGIFactory1(ref iid, out var factoryPtr) != 0 || factoryPtr == IntPtr.Zero)
            {
                return names;
            }

            var factory = (IDXGIFactory1)Marshal.GetObjectForIUnknown(factoryPtr);
            Marshal.Release(factoryPtr);

            try
            {
                for (uint index = 0; ; index++)
                {
                    if (factory.EnumAdapters1(index, out var adapter) != 0 || adapter is null)
                    {
                        break;
                    }

                    try
                    {
                        if (adapter.GetDesc1(out var desc) < 0)
                        {
                            continue;
                        }

                        // 去掉 WARP / Microsoft Basic Render Driver 这类软件适配器。
                        if ((desc.Flags & DXGI_ADAPTER_FLAG_SOFTWARE) != 0)
                        {
                            continue;
                        }

                        var chars = new char[desc.Description.Length];
                        for (var i = 0; i < chars.Length; i++)
                        {
                            chars[i] = (char)desc.Description[i];
                        }

                        var name = new string(chars).TrimEnd('\0').Trim();
                        if (name.Length > 0 &&
                            !names.Contains(name, StringComparer.OrdinalIgnoreCase))
                        {
                            names.Add(name);
                        }
                    }
                    finally
                    {
                        Marshal.ReleaseComObject(adapter);
                    }
                }
            }
            finally
            {
                Marshal.ReleaseComObject(factory);
            }
        }
        catch
        {
            // DXGI 不可用就当没有可选显卡，交给「自动」。
        }

        return names;
    }

    /// <summary>
    /// 把设置里存的显卡描述对到当前系统上的一个适配器，返回它的完整描述；
    /// 找不到（换机、拔了外接显卡）就返回 null，调用方回退到自动。
    /// </summary>
    public static string? Match(string? stored) => Match(stored, All());

    /// <summary>
    /// 同上，但用调用方已经枚举好的列表，避免设置页再枚举一遍。
    ///
    /// 顺序很重要：先完全相等，再容忍「驱动改名加了后缀」的单向前缀。
    /// 不能反向做 <c>stored.StartsWith(name)</c>——那样用户选了
    /// 「RTX 3080 Ti」时会被恰好是它前缀的「RTX 3080」抢走，静默用错卡。
    /// 前缀命中多块时也拒绝猜，宁可回退自动。
    /// </summary>
    public static string? Match(string? stored, IReadOnlyList<string> names)
    {
        if (string.IsNullOrWhiteSpace(stored))
        {
            return null;
        }

        foreach (var name in names)
        {
            if (string.Equals(name, stored, StringComparison.OrdinalIgnoreCase))
            {
                return name;
            }
        }

        string? hit = null;
        foreach (var name in names)
        {
            if (!name.StartsWith(stored, StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            if (hit is not null)
            {
                return null;
            }

            hit = name;
        }

        return hit;
    }

    [DllImport("dxgi.dll")]
    private static extern int CreateDXGIFactory1(ref Guid riid, out IntPtr factory);

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct DXGI_ADAPTER_DESC1
    {
        // WCHAR Description[128]，用 ushort[] 保证每元素 2 字节（不跟 CharSet 走）。
        [MarshalAs(UnmanagedType.ByValArray, SizeConst = 128)]
        public ushort[] Description;
        public uint VendorId;
        public uint DeviceId;
        public uint SubSysId;
        public uint Revision;
        public UIntPtr DedicatedVideoMemory;
        public UIntPtr DedicatedSystemMemory;
        public UIntPtr SharedSystemMemory;
        public long AdapterLuid;
        public uint Flags;
    }

    // vtable：IUnknown(3) + IDXGIObject(4) + IDXGIFactory(5) = 12 个方法之后才是 EnumAdapters1。
    // 前面这些只占位、不调用，签名无关紧要。
    [ComImport]
    [Guid("770aae78-f26f-4dba-a829-253c83d1b387")]
    [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IDXGIFactory1
    {
        [PreserveSig] int Slot0();
        [PreserveSig] int Slot1();
        [PreserveSig] int Slot2();
        [PreserveSig] int Slot3();
        [PreserveSig] int Slot4();
        [PreserveSig] int Slot5();
        [PreserveSig] int Slot6();
        [PreserveSig] int Slot7();
        [PreserveSig] int Slot8();

        [PreserveSig] int EnumAdapters1(uint adapter, out IDXGIAdapter1? result);
        [PreserveSig] int IsCurrent();
    }

    // vtable：IUnknown(3) + IDXGIObject(4) + IDXGIAdapter(3) = 10 个方法之后才是 GetDesc1。
    [ComImport]
    [Guid("29038f61-3839-4626-91fd-086879011a05")]
    [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IDXGIAdapter1
    {
        [PreserveSig] int Slot0();
        [PreserveSig] int Slot1();
        [PreserveSig] int Slot2();
        [PreserveSig] int Slot3();
        [PreserveSig] int Slot4();
        [PreserveSig] int Slot5();
        [PreserveSig] int Slot6();

        [PreserveSig] int GetDesc1(out DXGI_ADAPTER_DESC1 desc);
    }
}
