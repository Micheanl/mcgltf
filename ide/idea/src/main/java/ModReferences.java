package github.micheanl.mcgltf.idea;

import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.PsiReferenceRegistrar;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.toml.lang.psi.TomlKeyValue;
import org.toml.lang.psi.TomlLiteral;
import org.toml.lang.psi.ext.TomlLiteralKind;
import org.toml.lang.psi.ext.TomlLiteralKt;

public final class ModReferences extends PsiReferenceContributor {
    private static final String MOD = "net.neoforged.fml.common.Mod";

    @Override
    public void registerReferenceProviders(@NotNull PsiReferenceRegistrar registrar) {
        var ids = PlatformPatterns.psiElement(TomlLiteral.class)
                .inFile(PlatformPatterns.psiFile().withName("neoforge.mods.toml"));
        registrar.registerReferenceProvider(ids, new Provider(), PsiReferenceRegistrar.HIGHER_PRIORITY);
    }

    private static final class Provider extends PsiReferenceProvider {
        @Override
        public PsiReference @NotNull [] getReferencesByElement(
                @NotNull PsiElement element, @NotNull ProcessingContext context) {
            if (element instanceof TomlLiteral literal && literal.getParent() instanceof TomlKeyValue pair
                    && pair.getKey().textMatches("modId") && BuildAction.supports(element.getProject())
                    && TomlLiteralKt.getKind(literal) instanceof TomlLiteralKind.String value) {
                return new PsiReference[]{new Mod(literal, value)};
            }
            return PsiReference.EMPTY_ARRAY;
        }
    }

    private static final class Mod extends PsiReferenceBase<TomlLiteral> {
        private final String id;

        Mod(TomlLiteral literal, TomlLiteralKind.String value) {
            super(literal, value.getOffsets().getValue());
            id = value.getValue();
        }

        @Override
        public @Nullable PsiElement resolve() {
            var facade = JavaPsiFacade.getInstance(myElement.getProject());
            var scope = myElement.getResolveScope();
            if ("minecraft".equals(id)) {
                return facade.findClass("net.neoforged.fml.mclanguageprovider.MinecraftModContainer", scope);
            }
            var marker = facade.findClass(MOD, scope);
            if (marker == null) {
                return null;
            }
            var constants = facade.getConstantEvaluationHelper();
            for (var entry : AnnotatedElementsSearch.searchPsiClasses(marker, scope)) {
                var annotation = entry.getAnnotation(MOD);
                if (annotation == null) {
                    continue;
                }
                var name = annotation.findAttributeValue(PsiAnnotation.DEFAULT_REFERENCED_METHOD_NAME);
                if (name != null && id.equals(constants.computeConstantExpression(name))) {
                    return entry;
                }
            }
            return null;
        }
    }
}
