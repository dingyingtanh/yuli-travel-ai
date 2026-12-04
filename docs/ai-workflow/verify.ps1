$ErrorActionPreference = 'Stop'

$workspaceRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$strictUtf8 = [System.Text.UTF8Encoding]::new($false, $true)
$skillNames = @('software-architecture', 'api-documentation-cn', 'debugging', 'code-review', 'testing')
$markdownPaths = @(
    'AGENTS.md'
    'docs/ai-workflow/README.md'
    'docs/ai-workflow/policy.md'
    'docs/ai-workflow/standards.md'
)
$markdownPaths += $skillNames | ForEach-Object { ".agents/skills/$_/SKILL.md" }

$overridePath = Join-Path $workspaceRoot 'AGENTS.override.md'
if (Test-Path -LiteralPath $overridePath -PathType Leaf) {
    $overrideContent = [System.IO.File]::ReadAllText($overridePath)
    if (-not [string]::IsNullOrWhiteSpace($overrideContent)) {
        throw 'AGENTS.override.md takes precedence over the workflow entry point.'
    }
}

foreach ($relativePath in $markdownPaths) {
    $path = Join-Path $workspaceRoot $relativePath
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Missing workflow file: $relativePath"
    }

    $content = $strictUtf8.GetString([System.IO.File]::ReadAllBytes($path)).TrimStart([char]0xFEFF)
    if ([string]::IsNullOrWhiteSpace($content) -or $content.Contains([char]0)) {
        throw "Empty or invalid UTF-8 text: $relativePath"
    }

    if ($relativePath.EndsWith('/SKILL.md')) {
        $expectedName = Split-Path -Leaf (Split-Path -Parent $path)
        $frontMatter = [regex]::Match($content, '\A---\r?\n(?<fields>[\s\S]*?)\r?\n---(?:\r?\n|\z)')
        $fields = $frontMatter.Groups['fields'].Value
        $names = [regex]::Matches($fields, '(?m)^name:[ \t]*(?<value>[^\r\n]*)')
        $descriptions = [regex]::Matches($fields, '(?m)^description:[ \t]*(?<value>[^\r\n]*)')
        if ($names.Count -ne 1 -or $names[0].Groups['value'].Value.Trim() -cne $expectedName -or
            $descriptions.Count -ne 1 -or [string]::IsNullOrWhiteSpace($descriptions[0].Groups['value'].Value)) {
            throw "Invalid name or description in skill metadata: $relativePath"
        }
    }

    foreach ($link in [regex]::Matches($content, '\[[^\]\r\n]+\]\((?<target>[^)\r\n]+)\)')) {
        $target = $link.Groups['target'].Value
        if ($target -match '^(?:https?://|#)') {
            continue
        }

        $targetPath = [uri]::UnescapeDataString(($target -split '#', 2)[0])
        $resolvedTarget = Join-Path (Split-Path -Parent $path) $targetPath
        if (-not (Test-Path -LiteralPath $resolvedTarget)) {
            throw "Broken link in ${relativePath}: $target"
        }
    }
}

Write-Output "PASS: $($markdownPaths.Count) workflow documents, skill metadata, and local links."
