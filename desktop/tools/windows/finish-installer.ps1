# SPDX-License-Identifier: MPL-2.0
# Copyright (c) Legitimate LLC.
# What jpackage's installer lacks:
# - Opened by hand it ends with Pictureshow on the screen instead of a bar that disappears. A silent install starts nothing.
# - Before an update or a removal it asks an open Pictureshow to close, and it never restarts Windows: without this a silent removal
#   while the app is open restarts the computer without a question.
param([Parameter(Mandatory)][string] $Msi)
$ErrorActionPreference = 'Stop'
$installer = New-Object -ComObject WindowsInstaller.Installer
$database = $installer.OpenDatabase($Msi, 1)
foreach ($change in @(
    "INSERT INTO ``CustomAction`` (``Action``, ``Type``, ``Source``, ``Target``) VALUES ('OpenPictureshow', 226, 'INSTALLDIR', '""[INSTALLDIR]Pictureshow.exe""')",
    "INSERT INTO ``InstallUISequence`` (``Action``, ``Condition``, ``Sequence``) VALUES ('OpenPictureshow', 'NOT Installed', 1310)",
    "INSERT INTO ``CustomAction`` (``Action``, ``Type``, ``Source``, ``Target``) VALUES ('ClosePictureshow', 98, 'INSTALLDIR', '""[INSTALLDIR]Pictureshow.exe"" --close')",
    "INSERT INTO ``InstallExecuteSequence`` (``Action``, ``Condition``, ``Sequence``) VALUES ('ClosePictureshow', 'Installed OR JP_UPGRADABLE_FOUND', 1399)",
    "INSERT INTO ``Property`` (``Property``, ``Value``) VALUES ('REBOOT', 'ReallySuppress')"
)) { $view = $database.OpenView($change); $view.Execute(); $view.Close() }
$database.Commit()
