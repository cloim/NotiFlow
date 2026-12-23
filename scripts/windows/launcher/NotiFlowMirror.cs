// 콘솔 창 없이 NotiFlow 미러링 스크립트를 실행하는 작은 런처.
//   NotiFlowMirror.exe --device <id>   기기 하나를 연결해 미러링
//   NotiFlowMirror.exe --setup         기기 등록 도구
// 기기 ID는 소문자 영문, 숫자, 하이픈 32자 이하만 받는다. 연결 코드는 다루지 않는다.
using System;
using System.Diagnostics;
using System.IO;
using System.Text.RegularExpressions;

internal static class NotiFlowMirror
{
    [STAThread]
    private static int Main(string[] args)
    {
        string script, extra = "";
        if (args.Length == 2 && args[0] == "--device" && Regex.IsMatch(args[1], "^[a-z0-9][a-z0-9-]{0,31}$"))
        {
            script = "wireless-mirror.ps1";
            extra = " -Device " + args[1];
        }
        else if (args.Length == 1 && args[0] == "--setup")
        {
            script = "Setup-NotiFlowMirror.ps1";
        }
        else
        {
            return 2;
        }
        string dir = AppDomain.CurrentDomain.BaseDirectory;
        string powershell = Path.Combine(Environment.SystemDirectory, @"WindowsPowerShell\v1.0\powershell.exe");
        var info = new ProcessStartInfo
        {
            FileName = powershell,
            Arguments = "-NoLogo -NoProfile -NonInteractive -STA -ExecutionPolicy Bypass -File \"" +
                Path.Combine(dir, script) + "\"" + extra,
            WorkingDirectory = dir,
            UseShellExecute = false,
            CreateNoWindow = true
        };
        using (var process = Process.Start(info))
        {
            process.WaitForExit();
            return process.ExitCode;
        }
    }
}
