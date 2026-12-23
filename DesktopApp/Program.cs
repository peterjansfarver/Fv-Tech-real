using System;
using System.Windows.Forms;

namespace FreakyVilleLootTracker;

internal static class Program
{
    [STAThread]
    static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new MainForm());
    }
}
