#!/usr/bin/env python3
"""Regenerate the dependency-free, checked-in Xcode project."""
from pathlib import Path
import hashlib,json
root=Path(__file__).resolve().parents[1]
proj=root/'Replay.xcodeproj'
def id_of(tag): return hashlib.sha256(tag.encode()).hexdigest()[:24].upper()
def fmt(obj):
    if isinstance(obj,dict): return '{ '+' '.join(f'{fmt(k)} = {fmt(v)};' for k,v in obj.items())+' }'
    if isinstance(obj,list): return '( '+''.join(f'{fmt(v)}, ' for v in obj)+' )'
    if isinstance(obj,int): return str(obj)
    return json.dumps(obj,ensure_ascii=False)
objects={}
def ref(key): return id_of(key)
def add(key,isa,**props): objects[ref(key)]={'isa':isa,**props}; return ref(key)
files=[]; sources=[]; resources=[]
for file in sorted((root/'Replay').glob('*.swift')):
    r=add(file.name,'PBXFileReference',lastKnownFileType='sourcecode.swift',path=file.name,sourceTree='<group>')
    files.append(r); sources.append(add(file.name+' build','PBXBuildFile',fileRef=r))
files.append(add('plist','PBXFileReference',lastKnownFileType='text.plist.xml',path='Info.plist',sourceTree='<group>'))
if (root/'Replay'/'Replay.entitlements').exists():
    files.append(add('optional fonts entitlement','PBXFileReference',lastKnownFileType='text.plist.entitlements',
                     path='Replay.entitlements',sourceTree='<group>'))
if (root/'Replay'/'Replay-Catalyst.entitlements').exists():
    files.append(add('catalyst sandbox entitlement','PBXFileReference',lastKnownFileType='text.plist.entitlements',
                     path='Replay-Catalyst.entitlements',sourceTree='<group>'))
for name,kind,path,source in (
 ('Assets.xcassets','folder.assetcatalog','Assets.xcassets','<group>'),
 ('replay_signal.ttf','file','../app/src/main/res/font/replay_signal.ttf','SOURCE_ROOT'),
 ('tt2020.otf','file','../app/src/main/res/font/tt2020.otf','SOURCE_ROOT')):
    r=add(name,'PBXFileReference',lastKnownFileType=kind,path=path,sourceTree=source,name=name)
    files.append(r);resources.append(add(name+' build','PBXBuildFile',fileRef=r))
localized=[]
for locale in ('ru','en','de'):
    localized.append(add('Localizable '+locale,'PBXFileReference',lastKnownFileType='text.plist.strings',
                         name=locale,path=locale+'.lproj/Localizable.strings',sourceTree='<group>'))
localizable=add('Localizable.strings','PBXVariantGroup',children=localized,name='Localizable.strings',sourceTree='<group>')
files.append(localizable)
resources.append(add('Localizable.strings build','PBXBuildFile',fileRef=localizable))
product=add('product','PBXFileReference',explicitFileType='wrapper.application',includeInIndex=0,path='Replay.app',sourceTree='BUILT_PRODUCTS_DIR')
products=add('products','PBXGroup',children=[product],name='Products',sourceTree='<group>')
folder=add('source group','PBXGroup',children=files,path='Replay',sourceTree='<group>')
group=add('main group','PBXGroup',children=[folder,products],sourceTree='<group>')
phases=[add(name,kind,buildActionMask=2147483647,files=entries,runOnlyForDeploymentPostprocessing=0)
        for name,kind,entries in [('compile','PBXSourcesBuildPhase',sources),('frameworks','PBXFrameworksBuildPhase',[]),('resources','PBXResourcesBuildPhase',resources)]]
def configs(key,settings):
    cfg=[]
    for mode in ('Debug','Release'):
        s=dict(settings)
        if mode=='Debug': s.update(SWIFT_OPTIMIZATION_LEVEL='-Onone', DEBUG_INFORMATION_FORMAT='dwarf')
        cfg.append(add(f'{key} {mode}','XCBuildConfiguration',buildSettings=s,name=mode))
    return add(key,'XCConfigurationList',buildConfigurations=cfg,defaultConfigurationIsVisible=0,defaultConfigurationName='Release')
project_configs=configs('project configs',dict(SDKROOT='iphoneos',IPHONEOS_DEPLOYMENT_TARGET='17.0',SWIFT_VERSION='5.0',ALWAYS_SEARCH_USER_PATHS='NO',ENABLE_USER_SCRIPT_SANDBOXING='YES'))
target_configs=configs('target configs',dict(
    ASSETCATALOG_COMPILER_APPICON_NAME='AppIcon',CODE_SIGN_STYLE='Automatic',PRODUCT_NAME='Replay',
    CURRENT_PROJECT_VERSION='18',MARKETING_VERSION='0.10.0',PRODUCT_BUNDLE_IDENTIFIER='io.github.kiwedmix.replay.ios',
    TARGETED_DEVICE_FAMILY='1,2',SUPPORTED_PLATFORMS='iphoneos iphonesimulator macosx',
    SUPPORTS_MACCATALYST='YES',DERIVE_MACCATALYST_PRODUCT_BUNDLE_IDENTIFIER='YES',
    SUPPORTS_MAC_DESIGNED_FOR_IPHONE_IPAD='NO',
    **{'CODE_SIGN_ENTITLEMENTS[sdk=macosx*]':'Replay/Replay-Catalyst.entitlements'},
    INFOPLIST_FILE='Replay/Info.plist',GENERATE_INFOPLIST_FILE='NO',
    LD_RUNPATH_SEARCH_PATHS=['$(inherited)','@executable_path/Frameworks']))
target=add('Replay target','PBXNativeTarget',buildConfigurationList=target_configs,buildPhases=phases,buildRules=[],dependencies=[],
           name='Replay',productName='Replay',productReference=product,productType='com.apple.product-type.application')
project=add('Replay project','PBXProject',attributes={'LastSwiftUpdateCheck':1600,'LastUpgradeCheck':1600},buildConfigurationList=project_configs,
            compatibilityVersion='Xcode 14.0',developmentRegion='ru',hasScannedForEncodings=0,knownRegions=['ru','en','de','Base'],
            mainGroup=group,productRefGroup=products,projectDirPath='',projectRoot='',targets=[target])
scheme=proj/'xcshareddata/xcschemes';scheme.mkdir(parents=True,exist_ok=True)
(proj/'project.pbxproj').write_text('// !$*UTF8*$!\n{\narchiveVersion = 1;\nclasses = {};\nobjectVersion = 56;\nobjects = {\n'
    +''.join(f'\t{k} = {fmt(v)};\n' for k,v in objects.items())+f'}};\nrootObject = {project};\n}}\n')
entry=f'<BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="{target}" BuildableName="Replay.app" BlueprintName="Replay" ReferencedContainer="container:Replay.xcodeproj"/>'
(scheme/'Replay.xcscheme').write_text(f'''<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
  <BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES">
    <BuildActionEntries>
      <BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES">
        {entry}
      </BuildActionEntry>
    </BuildActionEntries>
  </BuildAction>
  <TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB"><Testables/></TestAction>
  <LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0">
    <BuildableProductRunnable runnableDebuggingMode="0">{entry}</BuildableProductRunnable>
  </LaunchAction>
  <ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES">
    <BuildableProductRunnable runnableDebuggingMode="0">{entry}</BuildableProductRunnable>
  </ProfileAction>
  <AnalyzeAction buildConfiguration="Debug"/>
  <ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>
''')
