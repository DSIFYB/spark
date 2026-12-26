#!/usr/bin/env python3
"""Keep old explicit Kotlin source-overlay scripts aware of fresh components.
Default checks only, use --apply after adding a reviewed extraction edge.
Does not touch JVM fixtures, tests that use exact JARs, or strings in Python source checks.
"""
from pathlib import Path
import argparse,re
ROOT=Path(__file__).resolve().parents[1]
# Direct compile-time dependencies introduced by extracting pre-existing code.
EDGES={
 'Api':('ApiWireJson','NativeToolContract','ApiCall','ApiDeadline','ApiDiagnostics'),
 'ApiCall':('ApiDeadline',), 'ApiDeadline':('ApiCall',), 'ApiDiagnostics':('ApiDeadline','NativeToolContract'),
 'ModelToolProtocol':('NativeToolContract','DocumentToolProtocol'), 'ArenaRunner':('ApiDeadline','ApiCall'), 'DeepResearch':('ApiDeadline','ApiCall'),
 'WebSearch':('ApiWireJson','ApiDeadline','ApiCall','ApiDiagnostics'),
 'Data':('ConfirmedFileCommit','ChatStatePolicy','PartialGenerationJournal'),
 'WorkspaceRepository':('ConfirmedFileCommit','WorkCodingJournal','WorkInputSources','WorkDocumentTools','WorkFollowupContext'), 'ConfirmedFileCommit':('PartialGenerationJournal',),
 'WorkRunner':('WorkCodingPolicy','WorkCodingJournal','WorkDocumentTools'), 'CodingToolProtocol':('WorkCodingPolicy','WorkCodingJournal'),
 'WorkService':('WorkCodingJournal','WorkDocumentTools','DocumentAccess','WorkInputSources'),
 'SparkTimerReceiver':('SparkTimerOperations',), 'SparkTimerReceiptCard':('SparkTimerOperations',),
 'MainActivity':('SparkStartupRoutes','ChatStatePolicy','SparkConversationViewport','SparkModeBodyMount','ExportStaging'), 'WorkActivity':('ExportStaging','WorkInputSources'), 'WorkspaceActivity':('ExportStaging',), 'DocumentEditorActivity':('ExportStaging',), 'GenerationService':('ChatStatePolicy','PartialGenerationJournal','GenerationPartialBuffer','DocumentAccess','DocumentToolProtocol'),
 'GenerationState':('PartialGenerationJournal','GenerationPartialBuffer','DocumentTurnScope','DocumentToolProtocol'), 'ArtifactStore':('DocumentExportVerification',),
 'DocumentExportVerification':('PdfReadback',),
 'DocumentTurnScope':('DocumentAccess',), 'DocumentToolProtocol':('DocumentAccess',),
 'DocumentAccess':('Attachment',), 'WorkDocumentTools':('DocumentToolProtocol','WorkInputSources'),
}
# Match explicit path groups used by shell compilation lists, not arbitrary name strings.
BRACES=re.compile(r'(?P<prefix>(?:"\$(?:[A-Za-z_][A-Za-z0-9_]*|\{[A-Za-z_][A-Za-z0-9_]*\})"/|app/src/main/java/dev/lumen/chat/|\.\./app/src/main/java/dev/lumen/chat/))\{(?P<names>[A-Za-z0-9_,]+)\}\.kt')
QUOTED=re.compile(r'"(?P<prefix>\$(?:[A-Za-z_][A-Za-z0-9_]*|\{[A-Za-z_][A-Za-z0-9_]*\})/)(?P<name>[A-Za-z0-9_]+)\.kt"')

def expand(names):
    seen=set(names); required=[];queue=list(names)
    while queue:
        name=queue.pop(0)
        for dep in EDGES.get(name,()):
            if dep not in seen:
                seen.add(dep);required.append(dep);queue.append(dep)
    return [*names,*required]

def update(text):
    # Separate complete logical shell lines; preserve explicit backslash continuation.
    # A dependency appearing in another optional source array is not automatically
    # considered present. Scope to the same command/array assignment only.
    blocks=re.split(r'(?<!\\)\n',text)
    def patch(block):
        matches=[*BRACES.finditer(block),*QUOTED.finditer(block)]
        if not matches:return block
        matches.sort(key=lambda m:m.start())
        existing=set()
        for m in matches:
            if 'names' in m.groupdict():existing.update(m['names'].split(','))
            else:existing.add(m['name'])
        added=set();parts=[];start=0
        for m in matches:
            names=m['names'].split(',') if 'names' in m.groupdict() else [m['name']]
            deps=[]
            for dep in expand(names)[len(names):]:
                if dep not in existing and dep not in added:deps.append(dep);added.add(dep)
            parts.append(block[start:m.start()]);start=m.end()
            if 'names' in m.groupdict():parts.append(m['prefix']+'{'+','.join(names+deps)+'}.kt')
            else:parts.append(m.group(0)+''.join(' "'+m['prefix']+dep+'.kt"' for dep in deps))
        parts.append(block[start:]);return ''.join(parts)
    result='\n'.join(patch(block) for block in blocks)
    # The PDF read-back component uses PDFBox already pinned in the Android build.
    # Old standalone overlays need its JARs on both compiler and runtime CP, not
    # on the Kotlin compiler's own launch classpath. Source-only text checks do not.
    if re.search(r'(?:\b(?:PdfReadback|DocumentAccess)(?:,|}\.kt|\.kt\"))',result) and 'SPARK_QA_PDF_CP=' not in result:
        var=re.search(r'(?m)^([A-Z]+)=[^\n]*LUMEN_TOOLCHAIN[^\n]*$',result)
        if var:
            name=var.group(1);ref='${'+name+'}'
            assignment='\nSPARK_QA_PDF_CP="'+':'.join(ref+x for x in ('/pdf/extracted/classes.jar','/pdf/bcprov.jar','/pdf/bcpkix.jar','/pdf/bcutil.jar'))+'"'
            result=result[:var.end()]+assignment+result[var.end():]
            def cp(m):
                content=m.group('cp')
                if 'compiler/*' in content or 'KOTLIN/*' in content or 'SPARK_QA_PDF_CP' in content:return m.group(0)
                return m.group('flag')+' "'+content+':$SPARK_QA_PDF_CP"'
            result=re.sub(r'(?P<flag>-(?:classpath|cp))\s+"(?P<cp>[^"\n]+)"',cp,result)
    return result

def main():
    a=argparse.ArgumentParser();a.add_argument('--apply',action='store_true');args=a.parse_args()
    count=0
    for p in sorted((ROOT/'qa').glob('*.sh')):
        if p.name.startswith(('refactor_','chat_document_','docs_access_','work_document_access_','longdoc_state_')):continue
        old=p.read_text();new=update(old)
        if old!=new:
            count+=1;print(p.relative_to(ROOT))
            if args.apply:p.write_text(new)
    print(f'{count} script(s) '+('updated' if args.apply else 'need reviewed dependency updates'))
    return 0 if args.apply or count==0 else 1
if __name__=='__main__':raise SystemExit(main())
